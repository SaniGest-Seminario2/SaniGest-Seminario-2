import { useState } from 'react'
import { Link } from 'react-router'
import { lotWithDate } from '@/features/inventory/model/lots'
import { useWarehouses } from '@/features/inventory/model/useWarehouses'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatQuantity, formatSignedQuantity } from '@/shared/lib/quantity'
import { Badge, DataTable, Pagination, type Column } from '@/shared/ui'
import { useGetStockMovementsQuery } from './api/productsApi'
import { ADJUSTMENT_REASON_LABELS } from './model/adjustments'
import { STOCK_MOVEMENT_LABELS, type StockMovement } from './model/types'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const doc = translator('documents')
const inventory = translator('inventory')

const PAGE_SIZE = 20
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
    { companyId, id, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const columns: readonly Column<StockMovement>[] = [
    { key: 'date', header: doc('date'), render: (m) => formatDateTime(m.occurredAt) },
    { key: 'kind', header: t('movement'), render: (m) => <MovementCell movement={m} serialized={serialized} /> },
    { key: 'document', header: t('document'), render: (m) => <DocumentLink movement={m} /> },
    ...(several ? [{ key: 'warehouse', header: inventory('warehouse'), render: (m: StockMovement) => nameOf(m.warehouseId) ?? '—' }] : []),
    { key: 'quantity', header: doc('quantity'), render: (m) => formatSignedQuantity(m.quantity) },
    { key: 'stockAfter', header: t('stock'), align: 'end', render: (m) => formatQuantity(m.stockAfter) },
  ]
  return (
    <>
      <p>{HISTORY_HINT}</p>
      <DataTable caption={t('stockHistory')} columns={columns} rows={data?.items} rowKey={(m) => m.id} loading={isFetching}
        error={error} onRetry={() => void refetch()} emptyState={<p>{NO_MOVEMENTS}</p>}
        footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
    </>
  )
}

/** With its lots or serial numbers, if it has any, and a warning if the document takes out more than there was. */
function MovementCell({ movement: m, serialized }: { movement: StockMovement; serialized: boolean }) {
  const lots = serialized ? t('movedSerials', { serials: m.lots.map((l) => l.lot).join(', ') })
    : t('movedLots', { lots: m.lots.map((l) => `${lotWithDate(l)} ${formatSignedQuantity(l.quantity)}`).join(', ') })
  return (
    <>
      {movementLabel(m)}
      {m.missing !== null && <> <Badge tone="warning">{t('missingStock', { quantity: formatQuantity(m.missing) })}</Badge></>}
      {m.lots.length > 0 && <p className={styles.lots}>{lots}</p>}
    </>
  )
}

/** Link to the purchase or the invoice, also from its returns, or to the transfer, if the user can open it; if not, only the number. */
export function DocumentLink({ movement: m }: { movement: Pick<StockMovement, 'kind' | 'documentId' | 'documentNumber'> }) {
  const { readableTypes } = usePurchasesAccess()
  const { canRead: canReadInvoices } = useInvoicesAccess()
  if (m.documentId === null) return <>—</>
  const label = m.documentNumber ?? t('viewDocument')
  if ((m.kind === 'PURCHASE' || m.kind === 'SUPPLIER_RETURN') && readableTypes.includes('PURCHASE')) return <Link to={`/purchases/${m.documentId}`}>{label}</Link>
  if ((m.kind === 'SALE' || m.kind === 'CUSTOMER_RETURN') && canReadInvoices) return <Link to={`/invoices/${m.documentId}`}>{label}</Link>
  // Whoever sees the history sees the transfers.
  if (m.kind === 'TRANSFER_OUT' || m.kind === 'TRANSFER_IN') return <Link to={`/inventory/transfers/${m.documentId}`}>{label}</Link>
  return <>{m.documentNumber ?? '—'}</>
}
