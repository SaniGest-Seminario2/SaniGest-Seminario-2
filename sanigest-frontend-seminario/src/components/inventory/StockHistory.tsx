import { useState } from 'react'
import { Link } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { lotWithDate } from '@/services/inventory/lots'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { useModuleEnabled } from '@/hooks/company/useModuleEnabled'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatQuantity, formatSignedQuantity } from '@/shared/lib/quantity'
import { Badge, DataTable, Pagination, type Column } from '@/components/ui'
import { useGetStockMovementsQuery } from '@/apis/inventory/stockApi'
import { ADJUSTMENT_REASON_LABELS } from '@/services/inventory/stockAdjustments'
import { STOCK_MOVEMENT_LABELS, type StockMovement } from '@/types/inventory'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const doc = translator('documents')
const inventory = translator('inventory')

const NO_MOVEMENTS = t('noMovements')
const HISTORY_HINT = t('historyHint')

function movementLabel({ kind, reason, notes }: StockMovement): string {
  if (kind === 'ADJUSTMENT' && reason) {
    const label = ADJUSTMENT_REASON_LABELS[reason]
    return notes ? t('adjustmentWithNotes', { reason: label, notes }) : t('adjustmentWith', { reason: label })
  }
  return STOCK_MOVEMENT_LABELS[kind]
}

/** Stock movements of a product, from most recent to oldest. */
export function StockHistory({ companyId, id, serialized }: { companyId: number; id: string; serialized: boolean }) {
  const [page, setPage] = useState(0)
  const { several, nameOf } = useWarehouses(companyId)
  const { data, error, isFetching, refetch } = useGetStockMovementsQuery(
    { companyId, id, page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const columns: readonly Column<StockMovement>[] = [
    { key: 'date', header: doc('date'), render: (movement) => formatDateTime(movement.occurredAt) },
    { key: 'kind', header: t('movement'), render: (movement) => <MovementCell movement={movement} serialized={serialized} /> },
    { key: 'document', header: t('document'), render: (movement) => <DocumentLink movement={movement} /> },
    ...(several ? [{ key: 'warehouse', header: inventory('warehouse'), render: (stockMovement: StockMovement) => nameOf(stockMovement.warehouseId) ?? '—' }] : []),
    { key: 'quantity', header: doc('quantity'), render: (movement) => formatSignedQuantity(movement.quantity) },
    { key: 'stockAfter', header: t('stock'), align: 'end', render: (movement) => formatQuantity(movement.stockAfter) },
  ]
  return (
    <>
      <p>{HISTORY_HINT}</p>
      <DataTable caption={t('stockHistory')} columns={columns} rows={data?.items} rowKey={(movement) => movement.id} loading={isFetching}
        error={error} onRetry={() => void refetch()} emptyState={<p>{NO_MOVEMENTS}</p>}
        footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
    </>
  )
}

/** With its lots or serial numbers, if it has any, and a warning if the document takes out more than there was. */
function MovementCell({ movement, serialized }: { movement: StockMovement; serialized: boolean }) {
  const lots = serialized ? t('movedSerials', { serials: movement.lots.map((lot) => lot.lot).join(', ') })
    : t('movedLots', { lots: movement.lots.map((lot) => `${lotWithDate(lot)} ${formatSignedQuantity(lot.quantity)}`).join(', ') })
  return (
    <>
      {movementLabel(movement)}
      {movement.missing !== null && <> <Badge tone="warning">{t('missingStock', { quantity: formatQuantity(movement.missing) })}</Badge></>}
      {movement.lots.length > 0 && <p className={styles.lots}>{lots}</p>}
    </>
  )
}

/** Link to the purchase or the invoice, also from its returns, or to the transfer, if the user can open it; if not, only the number. */
export function DocumentLink({ movement: month }: { movement: Pick<StockMovement, 'kind' | 'documentId' | 'documentNumber'> }) {
  const { readableTypes } = usePurchasesAccess()
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const hasWarehouses = useModuleEnabled('WAREHOUSES')
  if (month.documentId === null) return <>—</>
  const label = month.documentNumber ?? t('viewDocument')
  if ((month.kind === 'PURCHASE' || month.kind === 'SUPPLIER_RETURN') && readableTypes.includes('PURCHASE')) return <Link to={`/purchases/${month.documentId}`}>{label}</Link>
  if ((month.kind === 'SALE' || month.kind === 'CUSTOMER_RETURN') && canReadInvoices) return <Link to={`/invoices/${month.documentId}`}>{label}</Link>
  // Whoever sees the history sees the transfers, if the company uses the module.
  if ((month.kind === 'TRANSFER_OUT' || month.kind === 'TRANSFER_IN') && hasWarehouses) return <Link to={`/inventory/transfers/${month.documentId}`}>{label}</Link>
  return <>{month.documentNumber ?? '—'}</>
}
