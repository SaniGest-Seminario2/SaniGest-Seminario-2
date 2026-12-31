import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetStockLevelsQuery, type StockLevel } from '@/features/inventory/api/inventoryApi'
import { useWarehouses } from '@/features/inventory/model/useWarehouses'
import { WarehouseField } from '@/features/inventory/WarehouseField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatQuantity, formatSignedQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, BackLink, Button, DataTable, PageHeader, Panel, TextAreaField, type Column } from '@/shared/ui'
import { useAdjustStockMutation } from './api/productsApi'
import {
  ADJUSTMENT_MAX_LINES, ADJUSTMENT_NOTES_MAX, countedProblem, stockDifference, type AdjustStockRequest,
} from './model/adjustments'
import { STOCK_STATUS_LABELS, STOCK_STATUSES, type StockStatus } from './model/types'
import { useQuantityDecimals } from './model/useQuantityDecimals'
import { ProductsGuard } from './ProductsGuard'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

const PAGE_SIZE = 50
const UNCERTAIN = t('countUncertain')
const REJECTED = t('countRejected')
const TOO_MANY = t('countTooMany', { max: ADJUSTMENT_MAX_LINES })
const FILTERS = { stockStatus: STOCK_STATUSES } as const
const STOCK_OPTIONS = [
  { value: '', label: t('allStock') }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]

/** What was typed for a product. `expected`: the stock that was visible when typing started. */
type Entry = { id: string; sku: string; name: string; expected: string; text: string; serverError?: string }

export function StockCountRoute() {
  return <ProductsGuard need="adjust"><StockCountPage /></ProductsGuard>
}

/** Physical count: what was counted of each product is typed and everything is recorded together. What is not counted does not change. */
function StockCountPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const decimals = useQuantityDecimals(companyId)
  const list = useListQueryParams<never, { stockStatus: StockStatus }>({ filters: FILTERS })
  const warehouses = useWarehouses(companyId)
  const [chosen, setChosen] = useState('')
  const warehouseId = chosen || warehouses.defaultId
  const { currentData: data, error, isFetching, refetch } = useGetStockLevelsQuery(
    warehouseId ? { companyId, warehouseId, page: list.page, size: PAGE_SIZE, query: list.q, allProducts: true, ...list.filters } : skipToken,
    { refetchOnMountOrArgChange: true })
  const [entries, setEntries] = useState<readonly Entry[]>([])
  const [notes, setNotes] = useState('')
  const [notice, setNotice] = useState<{ variant: 'success' | 'error'; text: string } | null>(null)
  const [adjust] = useAdjustStockMutation()
  const idempotency = useIdempotencyKey()

  const problemOf = (entry: Entry) => entry.serverError ?? countedProblem(entry.text, entry.expected, 'COUNT', decimals)
  const remove = (id: string) => setEntries((all) => all.filter((e) => e.id !== id))

  function write(product: StockLevel, text: string) {
    setNotice(null)
    if (text.trim() === '') return remove(product.productId)
    setEntries((all) => {
      const current = all.find((e) => e.id === product.productId)
      // After a rejection it is counted again, against the stock that is visible now.
      const expected = current && !current.serverError ? current.expected : product.onHand
      const entry: Entry = { id: product.productId, sku: product.sku, name: product.productName, expected, text }
      return current ? all.map((e) => (e === current ? entry : e)) : [...all, entry]
    })
  }

  async function send(body: AdjustStockRequest) {
    setNotice(null)
    const { data: result, error: failure } = await adjust({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
    if (result) {
      idempotency.renew()
      setEntries([])
      setNotes('')
      setNotice({
        variant: 'success',
        text: t('countRecorded', { number: result.number, counted: result.countedProducts, changed: result.changedProducts }),
      })
      return
    }
    idempotency.rejected()
    if (isUncertainWrite(failure)) return setNotice({ variant: 'error', text: UNCERTAIN })
    const rejected = new Map<string, string>()
    for (const [field, message] of Object.entries(isApiError(failure) ? failure.fieldErrors : {})) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) rejected.set(body.lines[Number(line[1])].productId, message)
    }
    setEntries((all) => all.map((e) => ({ ...e, serverError: rejected.get(e.id) })))
    setNotice({ variant: 'error', text: rejected.size > 0 ? REJECTED : getErrorMessage(failure) })
  }
  const [submit, saving] = useSingleSubmit(send)

  const columns: readonly Column<StockLevel>[] = [
    { key: 'sku', header: 'SKU', render: (p) => p.sku },
    { key: 'name', header: t('product'), render: (p) => p.productName },
    { key: 'stock', header: t('inSaniGest'), align: 'end', render: (p) => formatQuantity(p.onHand) },
    {
      key: 'counted', header: t('counted'), align: 'end',
      render: (p) => {
        const entry = entries.find((e) => e.id === p.productId)
        return (
          <input className={styles.counted} inputMode="decimal" autoComplete="off" aria-label={t('countedOf', { name: p.productName })} disabled={saving}
            aria-invalid={entry && problemOf(entry) ? true : undefined} value={entry?.text ?? ''} onChange={(e) => write(p, e.target.value)} />
        )
      },
    },
  ]
  const reviewColumns: readonly Column<Entry>[] = [
    {
      key: 'name', header: t('product'),
      render: (e) => {
        const problem = problemOf(e)
        return <>{e.sku} · {e.name}{problem && <p className={styles.error}>{problem}</p>}</>
      },
    },
    { key: 'expected', header: t('inSaniGest'), align: 'end', render: (e) => formatQuantity(e.expected) },
    { key: 'counted', header: t('counted'), align: 'end', render: (e) => formatQuantity(e.text) },
    {
      key: 'difference', header: t('difference'), align: 'end',
      render: (e) => {
        const counted = normalizeQuantity(e.text)
        return counted === null ? '—' : formatSignedQuantity(stockDifference(counted, e.expected))
      },
    },
  ]
  const loadError = warehouses.error ?? error
  const tooMany = entries.length > ADJUSTMENT_MAX_LINES

  return (
    <>
      <BackLink to="/products" />
      <PageHeader title={t('stockCount')}
        description={t('countDescription')} />
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      <WarehouseField companyId={companyId} value={warehouseId} disabled={saving || entries.length > 0}
        hint={entries.length > 0 ? inventory('countLocked') : undefined}
        onChange={(id) => { setNotice(null); setChosen(id); list.setPage(0) }} />
      <ListPanel
        caption={t('productsToCount')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchPlaceholder'), label: t('searchProduct') }}
        filter={{
          label: t('stock'), value: list.filters.stockStatus ?? '', options: STOCK_OPTIONS,
          onChange: (value) => list.setFilter('stockStatus', value === '' ? undefined : (value as StockStatus)),
        }}
        showTotal noun={t('nounProducts')} columns={columns} rowKey={(p) => p.productId} data={data} loading={isFetching || warehouses.isLoading}
        errorMessage={loadError ? getErrorMessage(loadError) : null}
        onRetry={() => void (warehouses.error ? warehouses.refetch() : refetch())} onPageChange={list.setPage}
        emptyText={t('noProducts')} noResultsText={common('nothingFound')} filtered={list.hasFilters} />
      {entries.length > 0 && (
        <Panel as="section" className={styles.review}>
          <h2>{t('countSummary')}</h2>
          <DataTable bare caption={t('countSummary')} columns={reviewColumns} rows={entries} rowKey={(e) => e.id}
            actions={(e) => <Button variant="link" disabled={saving} onClick={() => remove(e.id)} aria-label={t('removeItem', { name: e.name })}>{t('remove')}</Button>} />
          <TextAreaField label={doc('remarks')} rows={2} maxLength={ADJUSTMENT_NOTES_MAX} placeholder={t('countNotesExample')}
            value={notes} disabled={saving} onChange={(e) => setNotes(e.target.value)} />
          {tooMany && <Alert variant="error">{TOO_MANY}</Alert>}
          <Actions>
            <Button loading={saving} loadingText={t('recording')} disabled={tooMany || entries.some((e) => problemOf(e) !== null)}
              onClick={() => void submit({
                reason: 'COUNT', notes: notes.trim() || null, ...(warehouses.several && { warehouseId }),
                lines: entries.map((e) => ({ productId: e.id, expectedStock: e.expected, countedStock: normalizeQuantity(e.text) as string })),
              })}>{t('recordCount')}</Button>
          </Actions>
        </Panel>
      )}
      <UnsavedChangesDialog when={entries.length > 0} />
    </>
  )
}
