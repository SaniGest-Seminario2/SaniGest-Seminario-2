import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useWarehouses, warehouseName } from '@/features/warehouses/model/useWarehouses'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel } from '@/shared/components/ListPanel'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { compareQuantities, formatQuantity } from '@/shared/lib/quantity'
import { Alert, Badge, Button, type Column } from '@/shared/ui'
import { useExportKardexMutation, useGetKardexQuery } from './api/stockApi'
import { useProductsAccess } from '@/features/access/productsAccess'
import {
  STOCK_MOVEMENT_KINDS, STOCK_MOVEMENT_LABELS, type KardexEntry, type KardexParams, type StockMovementKind,
} from './model/stockMovements'
import type { ProductDetail } from '@/features/products/model/types'
import { RevalueStockModal } from './RevalueStockModal'
import { DocumentLink } from './StockHistory'
import styles from './StockKardex.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

const PAGE_SIZE = 20
const EMPTY = '—'
const money = (value: string | null) => (value === null ? EMPTY : formatMoney(value))
const amount = (value: string | null) => <span className={styles.nowrap}>{money(value)}</span>
const units = (value: string) => formatQuantity(value.replace('-', ''))

function MovementCell({ entry: e, warehouse }: { entry: KardexEntry; warehouse: string | null }) {
  return (
    <>
      {STOCK_MOVEMENT_LABELS[e.kind]}{e.partNumber && ` · ${e.partNumber}`}{e.notes && ` — ${e.notes}`}
      {e.missing !== null && <> <Badge tone="warning">{t('missingStock', { quantity: formatQuantity(e.missing) })}</Badge></>}
      {e.costDifference !== null && <> <Badge tone="info">{t('costDifference', { amount: formatMoney(e.costDifference) })}</Badge></>}
      {warehouse && <span className={styles.warehouse}>{warehouse}</span>}
    </>
  )
}

const QUANTITIES: readonly Column<KardexEntry>[] = [
  { key: 'in', header: t('kardexIn'), align: 'end', render: (e) => (compareQuantities(e.quantity, '0') > 0 ? units(e.quantity) : EMPTY) },
  { key: 'out', header: t('kardexOut'), align: 'end', render: (e) => (compareQuantities(e.quantity, '0') < 0 ? units(e.quantity) : EMPTY) },
  { key: 'balance', header: t('stock'), align: 'end', render: (e) => formatQuantity(e.balance.quantity) },
]
const COSTS: readonly Column<KardexEntry>[] = [
  { key: 'unitCost', header: t('unitCost'), align: 'end', render: (e) => amount(e.unitCost) },
  { key: 'value', header: t('kardexValue'), align: 'end', render: (e) => amount(e.value) },
]
const BALANCE_VALUE: Column<KardexEntry> = {
  key: 'balanceValue', header: t('stockValue'), align: 'end', render: (e) => amount(e.balance.value),
}

/** What went in and out by date of the document, with its cost, and what there was before and after. */
export function StockKardex({ product }: { product: ProductDetail }) {
  const { companyId, id } = product
  const { canSeeCosts, canRevalue, canExportKardex } = useProductsAccess()
  const { warehouses, several, nameOf } = useWarehouses(companyId)
  const [filters, setFilters] = useState<Omit<KardexParams, 'companyId' | 'id'>>({})
  const [page, setPage] = useState(0)
  const [revaluing, setRevaluing] = useState(false)
  const [revalued, setRevalued] = useState<string | null>(null)
  const [exportKardex, { isLoading: exporting }] = useExportKardexMutation()
  const [exportError, setExportError] = useState<string | null>(null)
  const { from, to, warehouseId, kind } = filters
  const rangeError = from && to && from > to ? common('rangeError') : null
  const params: KardexParams = { companyId, id, ...filters }
  const { data, error, isFetching, refetch } = useGetKardexQuery(
    rangeError ? skipToken : { ...params, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const shown = rangeError ? undefined : data

  function filter(change: Partial<typeof filters>) {
    setFilters((current) => ({ ...current, ...change }))
    setPage(0)
  }
  async function exportCsv() {
    setExportError(null)
    const result = await exportKardex(params)
    if (result.error) setExportError(getErrorMessage(result.error))
  }

  // The average is of the whole company: a warehouse has units, not a value of its own.
  const showValue = canSeeCosts && !warehouseId
  const columns: readonly Column<KardexEntry>[] = [
    { key: 'date', header: doc('date'), render: (e) => <span className={styles.nowrap}>{formatBusinessDate(e.date)}</span> },
    { key: 'kind', header: t('movement'), render: (e) => <MovementCell entry={e} warehouse={several ? nameOf(e.warehouseId) ?? null : null} /> },
    { key: 'document', header: t('document'), render: (e) => <span className={styles.nowrap}><DocumentLink movement={e} /></span> },
    ...QUANTITIES,
    ...(canSeeCosts ? COSTS : []),
    ...(showValue ? [BALANCE_VALUE] : []),
  ]
  return (
    <>
      <p>{t('kardexHint')}</p>
      {revalued && <Alert variant="success">{t('revaluationRecorded', { number: revalued })}</Alert>}
      {canRevalue && product.currentStock !== null && compareQuantities(product.currentStock, '0') > 0 && (
        <div><Button variant="secondary" onClick={() => setRevaluing(true)}>{t('revalueStock')}</Button></div>
      )}
      <Indicators items={[
        { label: t('openingStockBalance'), value: shown && formatQuantity(shown.opening.quantity) },
        { label: t('closingStockBalance'), value: shown && formatQuantity(shown.closing.quantity) },
        ...(showValue ? [
          { label: t('openingValue'), value: shown && money(shown.opening.value) },
          { label: t('closingValue'), value: shown && money(shown.closing.value) },
        ] : []),
      ]} />
      <ListPanel caption={t('kardex')} filter={[]} columns={columns} rowKey={(e) => e.id} data={shown} loading={isFetching}
        extraFilters={(
          <>
            <label>{common('from')} <input type="date" value={from ?? ''} max={to}
              onChange={(event) => filter({ from: event.target.value || undefined })} /></label>
            <label>{common('to')} <input type="date" value={to ?? ''} min={from}
              onChange={(event) => filter({ to: event.target.value || undefined })} /></label>
            {several && (
              <select aria-label={inventory('warehouse')} value={warehouseId ?? ''}
                onChange={(event) => filter({ warehouseId: event.target.value || undefined })}>
                <option value="">{inventory('allWarehouses')}</option>
                {warehouses.map((w) => <option key={w.id} value={w.id}>{warehouseName(w)}</option>)}
              </select>
            )}
            <select aria-label={t('movement')} value={kind ?? ''}
              onChange={(event) => filter({ kind: (event.target.value || undefined) as StockMovementKind | undefined })}>
              <option value="">{t('allMovements')}</option>
              {STOCK_MOVEMENT_KINDS.map((k) => <option key={k} value={k}>{STOCK_MOVEMENT_LABELS[k]}</option>)}
            </select>
          </>
        )}
        filterError={rangeError} errorMessage={error ? getErrorMessage(error) : null} onRetry={() => void refetch()}
        onPageChange={setPage} emptyText={t('noMovements')} noResultsText={common('nothingFound')}
        filtered={Object.values(filters).some(Boolean)}
        footerAction={canExportKardex && (
          <Button variant="secondary" onClick={() => void exportCsv()} loading={exporting} loadingText={common('exporting')}
            disabled={!shown || shown.totalElements === 0}>{common('exportCsv')}</Button>
        )} />
      {exportError && <Alert variant="error">{exportError}</Alert>}
      <RevalueStockModal open={revaluing} product={product} onClose={() => setRevaluing(false)} onRevalued={setRevalued} />
    </>
  )
}
