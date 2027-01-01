import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { Navigate, useNavigate, useParams, useSearchParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import counting from '@/components/inventory/StockAdjustments.module.css'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordStatus } from '@/components/common/RecordStatus'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { compareQuantities, formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { Actions, Alert, BackLink, Button, DataTable, PageHeader, Panel, TextAreaField, type Column } from '@/components/ui'
import { useGetStockLevelsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLevel, StockTransfer, TransferDraft } from '@/types/inventory'
import { useCreateTransferMutation, useGetTransferQuery, useUpdateTransferMutation } from '@/apis/inventory/transfersApi'
import styles from '@/components/inventory/Inventory.module.css'
import { LotSelect } from '@/components/inventory/LotSelect'
import { quantityWith } from '@/services/inventory/serials'
import { quantityProblem, TRANSFER_MAX_LINES, TRANSFER_NOTES_MAX } from '@/services/inventory/transfers'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { SingleWarehouseNotice } from '@/components/inventory/SingleWarehouseNotice'
import { StockSerialsField } from '@/components/inventory/StockSerialsField'
import { WarehouseField } from '@/components/warehouses/WarehouseField'

const t = translator('transfers')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')
const products = translator('products')

const PAGE_SIZE = 20
const LIST = '/inventory/transfers'

/** What will be sent of a product. `available`: what there was in the source on typing it, if it is known. */
type Entry = { id: string; sku: string; name: string; text: string; available?: string; serverError?: string }

export function NewTransferRoute() {
  return <ProductsGuard need="adjust"><TransferForm /></ProductsGuard>
}

export function EditTransferRoute() {
  const { transferId = '' } = useParams()
  return <ProductsGuard need="adjust"><EditTransferPage key={transferId} id={transferId} /></ProductsGuard>
}

function EditTransferPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { data, error, isFetching, refetch } = useGetTransferQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  // As it was on opening: if someone else changes it, the server gives notice.
  const [opened, setOpened] = useState<StockTransfer | null>(null)
  if (!opened && data && !isFetching) setOpened(data)
  if (!opened) {
    return <RecordStatus error={isFetching ? undefined : error} listPath={LIST} onRetry={() => void refetch()} notFoundText={t('notFound')} />
  }
  if (opened.status !== 'DRAFT') return <Navigate replace to={`${LIST}/${id}`} />
  return <TransferForm transfer={opened} />
}

/** A draft: what is typed next to what there is in the source. Nothing moves until it is sent, from its page. */
function TransferForm({ transfer }: { transfer?: StockTransfer }) {
  const companyId = useActiveCompanyId() as number
  const navigate = useNavigate()
  const decimals = useQuantityDecimals(companyId)
  const warehouses = useWarehouses(companyId)
  const list = useListQueryParams({})
  const [chosenFrom, setChosenFrom] = useState(transfer?.fromWarehouseId ?? '')
  const [arrival] = useState(useSearchParams()[0].get('to') ?? '')
  const [to, setTo] = useState(transfer?.toWarehouseId ?? arrival)
  // Opened from the main warehouse, the goods come from another one.
  const proposed = arrival !== '' && arrival === warehouses.defaultId ? warehouses.active.find((w) => w.id !== arrival)?.id : undefined
  const from = chosenFrom || (proposed ?? warehouses.defaultId)
  const [notes, setNotes] = useState(transfer?.notes ?? '')
  const [entries, setEntries] = useState<readonly Entry[]>(
    () => transfer?.lines.map((l) => ({ id: l.productId, sku: l.sku, name: l.productName, text: l.quantity })) ?? [])
  /** By product, apart from the quantities: correcting one does not lose the lot. */
  const [lots, setLots] = useState<Readonly<Record<string, string>>>(
    () => Object.fromEntries(transfer?.lines.map((l) => [l.productId, l.lot ?? '']) ?? []))
  const [serials, setSerials] = useState<Readonly<Record<string, readonly string[]>>>(
    () => Object.fromEntries(transfer?.lines.map((l) => [l.productId, l.serials]) ?? []))
  const [touched, setTouched] = useState(false)
  const [checked, setChecked] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [fields, setFields] = useState<Readonly<Record<string, string>>>({})
  const { currentData: data, error, isFetching, refetch } = useGetStockLevelsQuery(
    from ? { companyId, warehouseId: from, page: list.page, size: PAGE_SIZE, query: list.q } : skipToken, { refetchOnMountOrArgChange: true })
  const [create] = useCreateTransferMutation()
  const [update] = useUpdateTransferMutation()
  const idempotency = useIdempotencyKey()

  const problemOf = (entry: Entry) => entry.serverError ?? quantityProblem(entry.text, decimals)
  const change = () => { setTouched(true); setNotice(null) }
  const remove = (id: string) => { change(); setEntries((all) => all.filter((e) => e.id !== id)) }

  function write(level: StockLevel, text: string) {
    if (text.trim() === '') return remove(level.productId)
    change()
    const entry: Entry = { id: level.productId, sku: level.sku, name: level.productName, text, available: level.available }
    setEntries((all) => (all.some((e) => e.id === entry.id) ? all.map((e) => (e.id === entry.id ? entry : e)) : [...all, entry]))
  }

  const chooseLot = (id: string, lot: string) => {
    change()
    setLots((all) => ({ ...all, [id]: lot }))
    setEntries((all) => all.map((e) => (e.id === id ? { ...e, serverError: undefined } : e)))
  }

  const chooseSerials = (id: string, next: string[]) => {
    change()
    setSerials((all) => ({ ...all, [id]: next }))
    setEntries((all) => all.map((e) => (e.id === id ? { ...e, text: quantityWith(e.text, serials[id] ?? [], next), serverError: undefined } : e)))
  }

  function chooseSource(id: string) {
    change()
    setChosenFrom(id)
    setFields({})
    list.setPage(0)
    // What was available was in the other one.
    setEntries((all) => all.map((e) => ({ ...e, available: undefined, serverError: undefined })))
  }

  async function send(body: TransferDraft) {
    setNotice(null)
    setFields({})
    const { data: saved, error: failure } = transfer
      ? await update({ companyId, id: transfer.id, body: { ...body, version: transfer.version } })
      : await create({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
    if (saved) {
      void navigate(`${LIST}/${saved.id}`, { replace: true, state: { ...LEAVE_CONFIRMED, saved: true } })
      return
    }
    idempotency.rejected()
    if (isUncertainWrite(failure)) return setNotice(t('uncertain'))
    const rejected = isApiError(failure) ? failure.fieldErrors : {}
    setFields(rejected)
    const lineErrors = new Map<string, string>()
    for (const [field, message] of Object.entries(rejected)) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) lineErrors.set(body.lines[Number(line[1])].productId, message)
    }
    setEntries((all) => all.map((e) => ({ ...e, serverError: lineErrors.get(e.id) })))
    setNotice(lineErrors.size > 0 ? t('rejectedLines') : rejected.status ?? getErrorMessage(failure, { 409: t('changed') }))
  }
  const [submit, saving] = useSingleSubmit(send)

  const toError = !checked ? undefined : to === '' ? t('chooseTo') : to === from ? t('sameWarehouse') : undefined
  const tooMany = entries.length > TRANSFER_MAX_LINES
  function save() {
    setChecked(true)
    if (to === '' || to === from || entries.length === 0 || tooMany || entries.some((e) => problemOf(e) !== null)) return
    void submit({
      fromWarehouseId: from, toWarehouseId: to, ...(notes.trim() && { notes: notes.trim() }),
      lines: entries.map((e) => ({ productId: e.id, quantity: normalizeQuantity(e.text) as string, ...(lots[e.id] && { lot: lots[e.id] }),
        ...(serials[e.id]?.length && { serials: [...serials[e.id]] }) })),
    })
  }

  const columns: readonly Column<StockLevel>[] = [
    { key: 'sku', header: 'SKU', render: (l) => l.sku },
    { key: 'name', header: products('product'), render: (l) => l.productName },
    { key: 'available', header: t('available'), align: 'end', render: (l) => formatQuantity(l.available) },
    {
      key: 'quantity', header: t('toSend'), align: 'end',
      render: (l) => {
        const entry = entries.find((e) => e.id === l.productId)
        return (
          <input className={counting.counted} inputMode="decimal" autoComplete="off" aria-label={t('toSendOf', { name: l.productName })}
            disabled={saving} aria-invalid={entry && problemOf(entry) ? true : undefined} value={entry?.text ?? ''}
            onChange={(e) => write(l, e.target.value)} />
        )
      },
    },
  ]
  const chosenColumns: readonly Column<Entry>[] = [
    {
      key: 'name', header: products('product'),
      render: (e) => {
        const quantity = normalizeQuantity(e.text)
        // It does not prevent saving: the goods may be about to arrive.
        const warning = quantity !== null && e.available !== undefined && compareQuantities(quantity, e.available) > 0
          ? t('onlyAvailable', { quantity: formatQuantity(e.available) }) : null
        const problem = problemOf(e) ?? warning
        return (
          <>
            {e.sku} · {e.name}
            <LotSelect companyId={companyId} productId={e.id} warehouseId={from} label={t('lotOf', { name: e.name })} value={lots[e.id] ?? ''} disabled={saving}
              onChange={(lot) => chooseLot(e.id, lot)} />
            <StockSerialsField companyId={companyId} productId={e.id} warehouseId={from} label={inventory('serialsOf', { name: e.name })} value={serials[e.id] ?? []}
              quantity={e.text} hint={t('serialsLater')} disabled={saving} onChange={(next) => chooseSerials(e.id, next)} />
            {problem && <p className={counting.error}>{problem}</p>}
          </>
        )
      },
    },
    { key: 'quantity', header: t('toSend'), align: 'end', render: (e) => formatQuantity(e.text) },
  ]
  const title = transfer ? t('editNumber', { number: transfer.number }) : t('new')

  if (!transfer && !warehouses.isLoading && !warehouses.error && !warehouses.several) {
    return <><BackLink to={LIST} /><PageHeader title={title} /><SingleWarehouseNotice /></>
  }
  const loadError = warehouses.error ?? error
  return (
    <>
      <BackLink to={transfer ? `${LIST}/${transfer.id}` : LIST}>{transfer ? t('backToTransfer') : undefined}</BackLink>
      <PageHeader title={title} description={t('formDescription')} />
      {notice && <Alert variant="error">{notice}</Alert>}
      <div className={styles.pair}>
        <WarehouseField companyId={companyId} value={from} onChange={chooseSource} label={inventory('goodsFrom')} disabled={saving} required
          error={fields.fromWarehouseId} />
        <WarehouseField companyId={companyId} value={to} onChange={(id) => { change(); setFields({}); setTo(id) }} label={inventory('goodsTo')}
          emptyLabel={t('chooseWarehouse')} disabled={saving} required error={toError ?? fields.toWarehouseId} />
      </div>
      <ListPanel
        caption={t('inSource')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: inventory('searchPlaceholder'), label: products('searchProduct') }}
        filter={[]} showTotal noun={products('nounProducts')} columns={columns} rowKey={(l) => l.productId} data={data}
        loading={isFetching || warehouses.isLoading} errorMessage={loadError ? getErrorMessage(loadError) : null}
        onRetry={() => void (warehouses.error ? warehouses.refetch() : refetch())} onPageChange={list.setPage}
        emptyText={t('nothingInSource')} noResultsText={common('nothingFound')} filtered={list.hasFilters} />
      <Panel as="section" className={counting.review}>
        <h2>{t('summary')}</h2>
        {entries.length === 0
          ? <p className={checked ? counting.error : undefined}>{t('noLines')}</p>
          : (
            <DataTable bare caption={t('summary')} columns={chosenColumns} rows={entries} rowKey={(e) => e.id}
              actions={(e) => (
                <Button variant="link" disabled={saving} onClick={() => remove(e.id)} aria-label={products('removeItem', { name: e.name })}>
                  {products('remove')}
                </Button>
              )} />
          )}
        <TextAreaField label={doc('remarks')} rows={2} maxLength={TRANSFER_NOTES_MAX} placeholder={t('notesExample')} value={notes} disabled={saving}
          error={fields.notes} onChange={(e) => { change(); setNotes(e.target.value) }} />
        {tooMany && <Alert variant="error">{t('tooMany', { max: TRANSFER_MAX_LINES })}</Alert>}
        <Actions>
          <Button loading={saving} loadingText={common('saving')} onClick={save}>{t('saveDraft')}</Button>
        </Actions>
      </Panel>
      <UnsavedChangesDialog when={touched} />
    </>
  )
}
