import { useState } from 'react'
import { Link } from 'react-router'
import { useWarehouses } from '@/features/inventory/model/useWarehouses'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatQuantity, formatSignedQuantity } from '@/shared/lib/quantity'
import { DataTable, Pagination, type Column } from '@/shared/ui'
import { useGetStockMovementsQuery } from './api/productsApi'
import { ADJUSTMENT_REASON_LABELS } from './model/adjustments'
import { STOCK_MOVEMENT_LABELS, type StockMovement } from './model/types'

const t = translator('products')
const doc = translator('documents')
const inventory = translator('inventory')

const PAGE_SIZE = 20
const NO_MOVEMENTS = t('noMovements')
const HISTORY_HINT = t('historyHint')
/** A note returns stock with the invoice or the purchase as the document, in the opposite direction to the usual one. */
function movementLabel({ kind, quantity, reason, notes }: StockMovement): string {
  if (kind === 'ADJUSTMENT' && reason) {
    const label = ADJUSTMENT_REASON_LABELS[reason]
    return notes ? t('adjustmentWithNotes', { reason: label, notes }) : t('adjustmentWith', { reason: label })
  }
  const out = quantity.startsWith('-')
  if (kind === 'SALES_INVOICE' && !out) return t('saleReturn')
  if (kind === 'PURCHASE' && out) return t('supplierReturn')
  return STOCK_MOVEMENT_LABELS[kind]
}

/** Stock movements of a product, from most recent to oldest. */
export function StockHistory({ companyId, id }: { companyId: number; id: string }) {
  const [page, setPage] = useState(0)
  const { several, nameOf } = useWarehouses(companyId)
  const { data, error, isFetching, refetch } = useGetStockMovementsQuery(
    { companyId, id, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const columns: readonly Column<StockMovement>[] = [
    { key: 'date', header: doc('date'), render: (m) => formatDateTime(m.occurredAt) },
    { key: 'kind', header: t('movement'), render: movementLabel },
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

/** Link to the purchase or the invoice if the user can open it; if not, only the number. */
function DocumentLink({ movement: m }: { movement: StockMovement }) {
  const { readableTypes } = usePurchasesAccess()
  const { canRead: canReadInvoices } = useInvoicesAccess()
  if (m.documentId === null) return <>—</>
  const label = m.documentNumber ?? t('viewDocument')
  if (m.kind === 'PURCHASE' && readableTypes.includes('PURCHASE')) return <Link to={`/purchases/${m.documentId}`}>{label}</Link>
  if (m.kind === 'SALES_INVOICE' && canReadInvoices) return <Link to={`/invoices/${m.documentId}`}>{label}</Link>
  return <>{m.documentNumber ?? '—'}</>
}
