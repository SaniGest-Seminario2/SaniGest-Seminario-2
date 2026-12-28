import { useState } from 'react'
import { getErrorMessage } from '@/shared/api'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DataTable, Spinner, type Column } from '@/shared/ui'
import { useGetReceptionsQuery } from './api/purchasesApi'
import { formatBusinessDate } from './model/mappers'
import { usePurchasesAccess } from './model/purchasesAccess'
import { RECEPTION_STATUS_LABELS, type PurchaseDetail, type Reception, type ReceptionProduct } from './model/types'
import { RECEPTION_TITLE, ReceptionModal } from './ReceptionModal'
import styles from './PurchaseReceptions.module.css'

export const DRAFT_RECEPTION = 'Un borrador no suma existencias. Al registrar la compra podrás anotar aquí lo que vaya llegando.'
export const COMPLETE_RECEPTION = 'Mercancía recibida completa al registrar la compra: sus cantidades se sumaron a las existencias de cada producto con control de inventario.'
export const NO_RECEPTIONS = 'Todavía no se ha recibido mercancía de esta compra.'

const PRODUCT_COLUMNS: readonly Column<ReceptionProduct>[] = [
  { key: 'product', header: 'Producto', render: (p) => p.productName },
  { key: 'ordered', header: 'Comprado', align: 'end', render: (p) => formatQuantity(p.ordered) },
  { key: 'received', header: 'Recibido', align: 'end', render: (p) => formatQuantity(p.received) },
  { key: 'pending', header: 'Pendiente', align: 'end', render: (p) => formatQuantity(p.pending) },
]

const RECEPTION_COLUMNS: readonly Column<Reception>[] = [
  { key: 'number', header: 'Recepción', render: (r) => r.number },
  { key: 'date', header: 'Fecha', render: (r) => formatBusinessDate(r.receptionDate) },
  { key: 'lines', header: 'Recibido', render: (r) => r.lines.map((l) => `${formatQuantity(l.quantity)} × ${l.productName}`).join(', ') },
  { key: 'notes', header: 'Observaciones', render: (r) => r.notes ?? '—' },
  { key: 'createdBy', header: 'Registrado por', render: (r) => r.createdBy },
]

/** Lo recibido y lo pendiente de una compra. Cada recepción suma existencias (docs/stock-movements.md del backend). */
export function Receptions({ purchase }: { purchase: PurchaseDetail }) {
  if (purchase.status === 'DRAFT') return <p>{DRAFT_RECEPTION}</p>
  return <RegisteredReceptions purchase={purchase} />
}

function RegisteredReceptions({ purchase: p }: { purchase: PurchaseDetail }) {
  const { updatableTypes } = usePurchasesAccess()
  const { data, error, isFetching, refetch } = useGetReceptionsQuery(
    { companyId: p.companyId, purchaseId: p.id }, { refetchOnMountOrArgChange: true })
  const [open, setOpen] = useState(false)
  const [registered, setRegistered] = useState<string | null>(null)
  if (!data) {
    if (isFetching || !error) return <Spinner label="Cargando recepciones" />
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  const complete = data.receptionStatus === 'COMPLETE'
  return (
    <div className={styles.section}>
      {registered && <Alert variant="success">Recepción {registered} registrada. Las existencias se actualizan en unos segundos.</Alert>}
      <p>{complete && data.receptions.length === 0 ? COMPLETE_RECEPTION : `Estado: ${RECEPTION_STATUS_LABELS[data.receptionStatus]}.`}</p>
      <DataTable caption="Productos de la compra" columns={PRODUCT_COLUMNS} rows={data.products} rowKey={(r) => r.productId} />
      {!(complete && data.receptions.length === 0) && (
        <>
          <h3>Entregas recibidas</h3>
          <DataTable caption="Entregas recibidas" columns={RECEPTION_COLUMNS} rows={data.receptions} rowKey={(r) => r.id}
            emptyState={<p>{NO_RECEPTIONS}</p>} />
        </>
      )}
      {!complete && updatableTypes.includes('PURCHASE') && (
        <div><Button onClick={() => { setRegistered(null); setOpen(true) }}>{RECEPTION_TITLE}</Button></div>
      )}
      <ReceptionModal open={open} companyId={p.companyId} data={data} refetch={refetch} onClose={() => setOpen(false)} onRegistered={setRegistered} />
    </div>
  )
}
