import { useState } from 'react'
import { Link } from 'react-router'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatQuantity, formatSignedQuantity } from '@/shared/lib/quantity'
import { DataTable, Pagination, type Column } from '@/shared/ui'
import { useGetStockMovementsQuery } from './api/productsApi'
import { ADJUSTMENT_REASON_LABELS } from './model/adjustments'
import { STOCK_MOVEMENT_LABELS, type StockMovement } from './model/types'

const PAGE_SIZE = 20
const NO_MOVEMENTS = 'Aún no hay movimientos de existencias.'
const HISTORY_HINT = 'Las existencias suben al recibir una compra o la devolución de un cliente, y bajan al emitir una factura o devolver mercancía a un proveedor. También cambian con los ajustes y los conteos físicos.'
/** Una nota devuelve existencias con la factura o la compra como documento, en el sentido contrario al habitual. */
function movementLabel({ kind, quantity, reason, notes }: StockMovement): string {
  if (kind === 'ADJUSTMENT' && reason) return `Ajuste: ${ADJUSTMENT_REASON_LABELS[reason]}${notes ? ` — ${notes}` : ''}`
  const out = quantity.startsWith('-')
  if (kind === 'SALES_INVOICE' && !out) return 'Devolución de venta'
  if (kind === 'PURCHASE' && out) return 'Devolución a proveedor'
  return STOCK_MOVEMENT_LABELS[kind]
}

/** Movimientos de existencias de un producto, del más reciente al más antiguo. */
export function StockHistory({ companyId, id }: { companyId: number; id: string }) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetStockMovementsQuery(
    { companyId, id, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const columns: readonly Column<StockMovement>[] = [
    { key: 'date', header: 'Fecha', render: (m) => formatDateTime(m.occurredAt) },
    { key: 'kind', header: 'Movimiento', render: movementLabel },
    { key: 'document', header: 'Documento', render: (m) => <DocumentLink movement={m} /> },
    { key: 'quantity', header: 'Cantidad', render: (m) => formatSignedQuantity(m.quantity) },
    { key: 'stockAfter', header: 'Existencias', align: 'end', render: (m) => formatQuantity(m.stockAfter) },
  ]
  return (
    <>
      <p>{HISTORY_HINT}</p>
      <DataTable caption="Historial de existencias" columns={columns} rows={data?.items} rowKey={(m) => m.id} loading={isFetching}
        error={error} onRetry={() => void refetch()} emptyState={<p>{NO_MOVEMENTS}</p>}
        footer={data && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
    </>
  )
}

/** Enlace a la compra o la factura si el usuario puede abrirla; si no, solo el número. */
function DocumentLink({ movement: m }: { movement: StockMovement }) {
  const { readableTypes } = usePurchasesAccess()
  const { canRead: canReadInvoices } = useInvoicesAccess()
  if (m.documentId === null) return <>—</>
  const label = m.documentNumber ?? 'Ver documento'
  if (m.kind === 'PURCHASE' && readableTypes.includes('PURCHASE')) return <Link to={`/purchases/${m.documentId}`}>{label}</Link>
  if (m.kind === 'SALES_INVOICE' && canReadInvoices) return <Link to={`/invoices/${m.documentId}`}>{label}</Link>
  return <>{m.documentNumber ?? '—'}</>
}
