import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetStockLevelsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLevel } from '@/types/inventory'
import { lotName } from '@/services/inventory/lots'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatQuantity, formatSignedQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, BackLink, Button, DataTable, PageHeader, Panel, TextAreaField, type Column } from '@/components/ui'
import { useAdjustStockMutation } from '@/apis/inventory/stockApi'
import { LotCountModal } from '@/components/inventory/LotCountModal'
import {
  ADJUSTMENT_MAX_LINES, ADJUSTMENT_NOTES_MAX, countedProblem, stockDifference, type AdjustStockRequest, type CountEntry,
} from '@/services/inventory/stockAdjustments'
import { STOCK_STATUS_LABELS, STOCK_STATUSES, type StockStatus } from '@/types/products'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { SerialCountModal } from '@/components/inventory/SerialCountModal'
import styles from '@/components/inventory/StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

const UNCERTAIN = t('countUncertain')
const REJECTED = t('countRejected')
const TOO_MANY = t('countTooMany', { max: ADJUSTMENT_MAX_LINES })
const FILTERS = { stockStatus: STOCK_STATUSES } as const
const STOCK_OPTIONS = [
  { value: '', label: t('allStock') }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]

const nameOf = (countEntry: CountEntry) => (countEntry.lot === undefined ? countEntry.name : `${countEntry.name} · ${lotName(countEntry.lot)}`)

export function StockCountRoute() {
  return <ProductsGuard need="adjust"><StockCountPage /></ProductsGuard>
}

/** Physical count: what was counted of each product is typed and everything is recorded together. What is not counted does not change. */
function StockCountPage() {
  const companyId = useActiveCompanyId() as number
  const decimals = useQuantityDecimals(companyId)
  const list = useListQueryParams<never, { stockStatus: StockStatus }>({ filters: FILTERS })
  const warehouses = useWarehouses(companyId)
  const [chosen, setChosen] = useState(useSearchParams()[0].get('warehouse') ?? '')
  const warehouseId = warehouses.active.some((warehouse) => warehouse.id === chosen) ? chosen : warehouses.defaultId
  const { currentData: data, error, isFetching, refetch } = useGetStockLevelsQuery(
    warehouseId ? { companyId, warehouseId, page: list.page, size: TABLE_PAGE_SIZE, query: list.q, allProducts: true, ...list.filters } : skipToken,
    { refetchOnMountOrArgChange: true })
  const [entries, setEntries] = useState<readonly CountEntry[]>([])
  const [countingLots, setCountingLots] = useState<StockLevel | null>(null)
  const [notes, setNotes] = useState('')
  const [notice, setNotice] = useState<{ variant: 'success' | 'error'; text: string } | null>(null)
  const [adjust] = useAdjustStockMutation()
  const idempotency = useIdempotencyKey()

  const problemOf = (entry: CountEntry) => entry.serverError ?? countedProblem(entry.text, entry.expected, 'COUNT', decimals)
  const removeEntry = (key: string) => setEntries((all) => all.filter((entry) => entry.key !== key))

  function writeCount(product: StockLevel, text: string) {
    setNotice(null)
    if (text.trim() === '') return removeEntry(product.productId)
    setEntries((all) => {
      const current = all.find((entry) => entry.key === product.productId)
      // After a rejection it is counted again, against the stock that is visible now.
      const expected = current && !current.serverError ? current.expected : product.onHand
      const entry: CountEntry = { key: product.productId, productId: product.productId, sku: product.sku, name: product.productName, expected, text }
      return current ? all.map((line) => (line === current ? entry : line)) : [...all, entry]
    })
  }

  function writeLots(product: StockLevel, counted: CountEntry[]) {
    setNotice(null)
    setEntries((all) => [...all.filter((line) => line.productId !== product.productId), ...counted])
    setCountingLots(null)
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
    const rejected = new Map<number, string>()
    for (const [field, message] of Object.entries(isApiError(failure) ? failure.fieldErrors : {})) {
      const line = /^lines\.(\d+)\./.exec(field)
      if (line) rejected.set(Number(line[1]), message)
    }
    setEntries((all) => all.map((line, index) => ({ ...line, serverError: rejected.get(index) })))
    setNotice({ variant: 'error', text: rejected.size > 0 ? REJECTED : getErrorMessage(failure) })
  }
  const [submit, saving] = useSingleSubmit(send)

  const columns: readonly Column<StockLevel>[] = [
    { key: 'sku', header: 'SKU', render: (level) => level.sku },
    { key: 'name', header: t('product'), render: (level) => level.productName },
    { key: 'stock', header: t('inSaniGest'), align: 'end', render: (level) => formatQuantity(level.onHand) },
    {
      key: 'counted', header: t('counted'), align: 'end',
      render: (level) => {
        if (level.tracking === 'SERIAL') {
          const counted = entries.filter((line) => line.productId === level.productId)
          return (
            <>
              <Button variant="link" disabled={saving} onClick={() => setCountingLots(level)} aria-label={t('countSerialsOf', { name: level.productName })}>{t('countSerials')}</Button>
              {counted.length > 0 && <p className={styles.lots}>{t('serialDifferences', { count: counted.filter((line) => line.text !== line.expected).length })}</p>}
            </>
          )
        }
        if (level.tracking === 'LOT') {
          const lots = entries.filter((line) => line.productId === level.productId).length
          return (
            <>
              <Button variant="link" disabled={saving} onClick={() => setCountingLots(level)} aria-label={t('countLotsOf', { name: level.productName })}>{t('countLots')}</Button>
              {lots > 0 && <p className={styles.lots}>{t('lotsCounted', { count: lots })}</p>}
            </>
          )
        }
        const entry = entries.find((line) => line.key === level.productId)
        return (
          <input className={styles.counted} inputMode="decimal" autoComplete="off" aria-label={t('countedOf', { name: level.productName })} disabled={saving}
            aria-invalid={entry && problemOf(entry) ? true : undefined} value={entry?.text ?? ''} onChange={(event) => writeCount(level, event.target.value)} />
        )
      },
    },
  ]
  const reviewColumns: readonly Column<CountEntry>[] = [
    {
      key: 'name', header: t('product'),
      render: (line) => {
        const problem = problemOf(line)
        return <>{line.sku} · {nameOf(line)}{problem && <p className={styles.error}>{problem}</p>}</>
      },
    },
    { key: 'expected', header: t('inSaniGest'), align: 'end', render: (line) => formatQuantity(line.expected) },
    { key: 'counted', header: t('counted'), align: 'end', render: (line) => formatQuantity(line.text) },
    {
      key: 'difference', header: t('difference'), align: 'end',
      render: (line) => {
        const counted = normalizeQuantity(line.text)
        return counted === null ? '—' : formatSignedQuantity(stockDifference(counted, line.expected))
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
        showTotal noun={t('nounProducts')} columns={columns} rowKey={(level) => level.productId} data={data} loading={isFetching || warehouses.isLoading}
        errorMessage={loadError ? getErrorMessage(loadError) : null}
        onRetry={() => void (warehouses.error ? warehouses.refetch() : refetch())} onPageChange={list.setPage}
        emptyText={t('noProducts')} noResultsText={common('nothingFound')} filtered={list.hasFilters} />
      {entries.length > 0 && (
        <Panel as="section" className={styles.review}>
          <h2>{t('countSummary')}</h2>
          <DataTable bare caption={t('countSummary')} columns={reviewColumns} rows={entries} rowKey={(line) => line.key}
            actions={(line) => <Button variant="link" disabled={saving} onClick={() => removeEntry(line.key)} aria-label={t('removeItem', { name: nameOf(line) })}>{t('remove')}</Button>} />
          <TextAreaField label={doc('remarks')} rows={2} maxLength={ADJUSTMENT_NOTES_MAX} placeholder={t('countNotesExample')}
            value={notes} disabled={saving} onChange={(event) => setNotes(event.target.value)} />
          {tooMany && <Alert variant="error">{TOO_MANY}</Alert>}
          <Actions>
            <Button loading={saving} loadingText={t('recording')} disabled={tooMany || entries.some((line) => problemOf(line) !== null)}
              onClick={() => void submit({
                reason: 'COUNT', notes: notes.trim() || null, ...(warehouses.several && { warehouseId }),
                lines: entries.map((line) => ({
                  productId: line.productId, ...(line.lot && { lot: line.lot }), ...(line.expiresOn && { expiresOn: line.expiresOn }),
                  expectedStock: line.expected, countedStock: normalizeQuantity(line.text) as string,
                })),
              })}>{t('recordCount')}</Button>
          </Actions>
        </Panel>
      )}
      {countingLots?.tracking === 'SERIAL' && (
        <SerialCountModal companyId={companyId} warehouseId={warehouseId} product={countingLots}
          entries={entries.filter((line) => line.productId === countingLots.productId)} onClose={() => setCountingLots(null)}
          onCounted={(counted) => writeLots(countingLots, counted)} />
      )}
      {countingLots?.tracking === 'LOT' && (
        <LotCountModal companyId={companyId} warehouseId={warehouseId} product={countingLots} quantityDecimals={decimals}
          entries={entries.filter((line) => line.productId === countingLots.productId)} onClose={() => setCountingLots(null)}
          onCounted={(counted) => writeLots(countingLots, counted)} />
      )}
      <UnsavedChangesDialog when={entries.length > 0} />
    </>
  )
}
