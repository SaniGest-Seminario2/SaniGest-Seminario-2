import { useState } from 'react'
import { Link } from 'react-router'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { DataTable, Pagination, type Column } from '@/shared/ui'
import { useGetStockMovementsQuery } from './api/productsApi'
import { STOCK_MOVEMENT_LABELS, type StockMovement } from './model/types'

const PAGE_SIZE = 20
const NO_MOVEMENTS = 'Aún no hay movimientos de existencias.'
const HISTORY_HINT = 'Las existencias suben al registrar una compra con recepción completa o una devolución, y bajan al emitir una factura.'
const RETURN_LABEL = 'Devolución de venta'
/** Una nota de crédito devuelve existencias con la factura como documento. */
const isReturn = (m: StockMovement) => m.kind === 'SALES_INVOICE' && !m.quantity.startsWith('-')

/** `"-2.5"` → `"−2.5"`; `"120"` → `"+120"`. */
const signedQuantity = (value: string) =>
  (value.startsWith('-') ? `−${formatQuantity(value.slice(1))}` : `+${formatQuantity(value)}`)

/** Movimientos de existencias de un producto, del más reciente al más antiguo. */
export function StockHistory({ companyId, id }: { companyId: number; id: string }) {
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetStockMovementsQuery(
    { companyId, id, page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })
  const columns: readonly Column<StockMovement>[] = [
    { key: 'date', header: 'Fecha', render: (m) => formatDateTime(m.occurredAt) },
    { key: 'kind', header: 'Movimiento', render: (m) => (isReturn(m) ? RETURN_LABEL : STOCK_MOVEMENT_LABELS[m.kind]) },
    { key: 'document', header: 'Documento', render: (m) => <DocumentLink movement={m} /> },
    { key: 'quantity', header: 'Cantidad', render: (m) => signedQuantity(m.quantity) },
    { key: 'stockAfter', header: 'Existencias', render: (m) => formatQuantity(m.stockAfter) },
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
