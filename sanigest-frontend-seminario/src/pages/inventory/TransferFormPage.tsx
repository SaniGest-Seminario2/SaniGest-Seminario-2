import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { Navigate, useNavigate, useParams, useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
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

const LIST = '/inventory/transfers'

/** What will be sent of a product. `available`: what there was in the source on typing it, if it is known. */
type TransferEntry = { id: string; sku: string; name: string; text: string; available?: string; serverError?: string }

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
  const proposed = arrival !== '' && arrival === warehouses.defaultId ? warehouses.active.find((warehouse) => warehouse.id !== arrival)?.id : undefined
  const from = chosenFrom || (proposed ?? warehouses.defaultId)
  const [notes, setNotes] = useState(transfer?.notes ?? '')
  const [entries, setEntries] = useState<readonly TransferEntry[]>(
    () => transfer?.lines.map((line) => ({ id: line.productId, sku: line.sku, name: line.productName, text: line.quantity })) ?? [])
  /** By product, apart from the quantities: correcting one does not lose the lot. */
  const [lots, setLots] = useState<Readonly<Record<string, string>>>(
    () => Object.fromEntries(transfer?.lines.map((line) => [line.productId, line.lot ?? '']) ?? []))
  const [serials, setSerials] = useState<Readonly<Record<string, readonly string[]>>>(
    () => Object.fromEntries(transfer?.lines.map((line) => [line.productId, line.serials]) ?? []))
  const [touched, setTouched] = useState(false)
  const [checked, setChecked] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [fields, setFields] = useState<Readonly<Record<string, string>>>({})
  const { currentData: data, error, isFetching, refetch } = useGetStockLevelsQuery(
    from ? { companyId, warehouseId: from, page: list.page, size: TABLE_PAGE_SIZE, query: list.q } : skipToken, { refetchOnMountOrArgChange: true })
  const [create] = useCreateTransferMutation()
  const [update] = useUpdateTransferMutation()
  const idempotency = useIdempotencyKey()

  const problemOf = (entry: TransferEntry) => entry.serverError ?? quantityProblem(entry.text, decimals)
  const markChanged = () => { setTouched(true); setNotice(null) }
  const removeEntry = (id: string) => { markChanged(); setEntries((all) => all.filter((entry) => entry.id !== id)) }

  function writeQuantity(level: StockLevel, text: string) {
    if (text.trim() === '') return removeEntry(level.productId)
    markChanged()
    const entry: TransferEntry = { id: level.productId, sku: level.sku, name: level.productName, text, available: level.available }
    setEntries((all) => (all.some((existing) => existing.id === entry.id) ? all.map((existing) => (existing.id === entry.id ? entry : existing)) : [...all, entry]))
  }

  const chooseLot = (id: string, lot: string) => {
    markChanged()
    setLots((all) => ({ ...all, [id]: lot }))
    setEntries((all) => all.map((entry) => (entry.id === id ? { ...entry, serverError: undefined } : entry)))
  }

  const chooseSerials = (id: string, next: string[]) => {
    markChanged()
    setSerials((all) => ({ ...all, [id]: next }))
    setEntries((all) => all.map((entry) => (entry.id === id ? { ...entry, text: quantityWith(entry.text, serials[id] ?? [], next), serverError: undefined } : entry)))
  }

  function chooseSource(id: string) {
    markChanged()
    setChosenFrom(id)
    // A warehouse does not send to itself.
    if (id === to) setTo('')
    setFields({})
    list.setPage(0)
    // What was available was in the other one.
    setEntries((all) => all.map((entry) => ({ ...entry, available: undefined, serverError: undefined })))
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
    setEntries((all) => all.map((entry) => ({ ...entry, serverError: lineErrors.get(entry.id) })))
    setNotice(lineErrors.size > 0 ? t('rejectedLines') : rejected.status ?? getErrorMessage(failure, { 409: t('changed') }))
  }
  const [submit, saving] = useSingleSubmit(send)

  const toError = checked && to === '' ? t('chooseTo') : undefined
  const tooMany = entries.length > TRANSFER_MAX_LINES
  function save() {
    setChecked(true)
    if (to === '' || entries.length === 0 || tooMany || entries.some((entry) => problemOf(entry) !== null)) return
    void submit({
      fromWarehouseId: from, toWarehouseId: to, ...(notes.trim() && { notes: notes.trim() }),
      lines: entries.map((entry) => ({ productId: entry.id, quantity: normalizeQuantity(entry.text) as string, ...(lots[entry.id] && { lot: lots[entry.id] }),
        ...(serials[entry.id]?.length && { serials: [...serials[entry.id]] }) })),
    })
  }

  const columns: readonly Column<StockLevel>[] = [
    { key: 'sku', header: 'SKU', render: (level) => level.sku },
    { key: 'name', header: products('product'), render: (level) => level.productName },
    { key: 'available', header: t('available'), align: 'end', render: (level) => formatQuantity(level.available) },
    {
      key: 'quantity', header: t('toSend'), align: 'end',
      render: (level) => {
        const entry = entries.find((entry) => entry.id === level.productId)
        return (
          <input className={counting.counted} inputMode="decimal" autoComplete="off" aria-label={t('toSendOf', { name: level.productName })}
            disabled={saving} aria-invalid={entry && problemOf(entry) ? true : undefined} value={entry?.text ?? ''}
            onChange={(event) => writeQuantity(level, event.target.value)} />
        )
      },
    },
  ]
  const chosenColumns: readonly Column<TransferEntry>[] = [
    {
      key: 'name', header: products('product'),
      render: (entry) => {
        const quantity = normalizeQuantity(entry.text)
        // It does not prevent saving: the goods may be about to arrive.
        const warning = quantity !== null && entry.available !== undefined && compareQuantities(quantity, entry.available) > 0
          ? t('onlyAvailable', { quantity: formatQuantity(entry.available) }) : null
        const problem = problemOf(entry) ?? warning
        return (
          <>
            {entry.sku} · {entry.name}
            <LotSelect companyId={companyId} productId={entry.id} warehouseId={from} label={t('lotOf', { name: entry.name })} value={lots[entry.id] ?? ''} disabled={saving}
              onChange={(lot) => chooseLot(entry.id, lot)} />
            <StockSerialsField companyId={companyId} productId={entry.id} warehouseId={from} label={inventory('serialsOf', { name: entry.name })} value={serials[entry.id] ?? []}
              quantity={entry.text} hint={t('serialsLater')} disabled={saving} onChange={(next) => chooseSerials(entry.id, next)} />
            {problem && <p className={counting.error}>{problem}</p>}
          </>
        )
      },
    },
    { key: 'quantity', header: t('toSend'), align: 'end', render: (entry) => formatQuantity(entry.text) },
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
        <WarehouseField companyId={companyId} value={to} onChange={(id) => { markChanged(); setFields({}); setTo(id) }} label={inventory('goodsTo')}
          emptyLabel={t('chooseWarehouse')} excludedId={from} disabled={saving} required error={toError ?? fields.toWarehouseId} />
      </div>
      <ListPanel
        caption={t('inSource')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: inventory('searchPlaceholder'), label: products('searchProduct') }}
        filter={[]} showTotal noun={products('nounProducts')} columns={columns} rowKey={(level) => level.productId} data={data}
        loading={isFetching || warehouses.isLoading} errorMessage={loadError ? getErrorMessage(loadError) : null}
        onRetry={() => void (warehouses.error ? warehouses.refetch() : refetch())} onPageChange={list.setPage}
        emptyText={t('nothingInSource')} noResultsText={common('nothingFound')} filtered={list.hasFilters} />
      <Panel as="section" className={counting.review}>
        <h2>{t('summary')}</h2>
        {entries.length === 0
          ? <p className={checked ? counting.error : undefined}>{t('noLines')}</p>
          : (
            <DataTable bare caption={t('summary')} columns={chosenColumns} rows={entries} rowKey={(entry) => entry.id}
              actions={(entry) => (
                <Button variant="link" disabled={saving} onClick={() => removeEntry(entry.id)} aria-label={products('removeItem', { name: entry.name })}>
                  {products('remove')}
                </Button>
              )} />
          )}
        <TextAreaField label={doc('remarks')} rows={2} maxLength={TRANSFER_NOTES_MAX} placeholder={t('notesExample')} value={notes} disabled={saving}
          error={fields.notes} onChange={(event) => { markChanged(); setNotes(event.target.value) }} />
        {tooMany && <Alert variant="error">{t('tooMany', { max: TRANSFER_MAX_LINES })}</Alert>}
        <Actions>
          <Button loading={saving} loadingText={common('saving')} onClick={save}>{t('saveDraft')}</Button>
        </Actions>
      </Panel>
      <UnsavedChangesDialog when={touched} />
    </>
  )
}
