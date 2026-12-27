import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import { POLL_MS } from '@/features/invoices/model/types'
import { usedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import { getErrorMessage } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatDateTime } from '@/shared/lib/formatDate'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import {
  Actions, Alert, Button, ConfirmDialog, DataTable, DetailList, LinkButton, Modal, PageHeader, Panel, TextAreaField, type Column,
} from '@/shared/ui'
import { usePurchasesAccess } from '../model/purchasesAccess'
import { PAYMENT_CONDITION_LABELS } from '../model/types'
import styles from '../PurchaseDetailPage.module.css'
import { useGetReceivedInvoiceQuery, useRespondReceivedInvoiceMutation } from './receivedInvoicesApi'
import { ReceivedGuard } from './ReceivedGuard'
import { ReceivedStatusBadge } from './ReceivedStatusBadge'
import { REASON_MAX, receivedPath, type ReceivedInvoice, type ReceivedLine, type ReceivedResponse } from './types'

const LIST = '/purchases/received'
const ANSWERED = 'La factura ya fue respondida. Cierra esta ventana para ver la respuesta.'

export function ReceivedInvoiceRoute() {
  const { receivedId = '' } = useParams()
  return <ReceivedGuard><ReceivedInvoicePage key={receivedId} id={receivedId} /></ReceivedGuard>
}

function ReceivedInvoicePage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const listPath = listPathFrom(useLocation().state, LIST)
  const { currentData } = useGetReceivedInvoiceQuery({ companyId, id })
  // La respuesta se envía en segundo plano.
  const waiting = currentData !== undefined && currentData.status !== 'PENDING' && !currentData.responseSent
  const { data, error, isFetching, refetch } = useGetReceivedInvoiceQuery({ companyId, id },
    { refetchOnMountOrArgChange: true, pollingInterval: waiting ? POLL_MS : 0 })
  return (
    <>
      <PageHeader title="Factura recibida" description="Factura electrónica que te envió un proveedor." />
      {data && !error
        ? <ReceivedCard companyId={companyId} invoice={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Esta factura no existe o ya no está disponible." />}
    </>
  )
}

const COLUMNS: readonly Column<ReceivedLine>[] = [
  { key: 'description', header: 'Descripción', render: (l) => l.description },
  { key: 'quantity', header: 'Cantidad', render: (l) => formatQuantity(l.quantity) },
  { key: 'price', header: 'Precio', render: (l) => formatMoney(l.unitPrice) },
  { key: 'discount', header: 'Descuento', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'itbis', header: 'ITBIS', render: (l) => `${trimPercent(l.itbisRate)}%` },
  { key: 'total', header: 'Total', render: (l) => formatMoney(l.total) },
]

function ReceivedCard({ companyId, invoice: r, listPath }: { companyId: number; invoice: ReceivedInvoice; listPath: string }) {
  const canRespond = usePermission('PURCHASES_CREATE')
  const { canCreate } = usePurchasesAccess()
  const { canCreate: canCreateSupplier } = useSuppliersAccess()
  const [answering, setAnswering] = useState<ReceivedResponse['decision'] | null>(null)
  const canRegister = r.status !== 'REJECTED' && r.purchase === null
  return (
    <Panel as="article" className={styles.panel}>
      <div className={styles.header}>
        <h2>{r.ncf} · {r.issuerName}</h2>
        <LinkButton to={listPath}>Volver al listado</LinkButton>
      </div>
      <div className={styles.status}>
        <ReceivedStatusBadge status={r.status} />
        {r.status === 'PENDING'
          ? <span>Dile a tu proveedor si la aceptas.</span>
          : <span>{r.responseSent ? 'Respuesta comunicada al proveedor y a la DGII.' : 'Enviando la respuesta…'}</span>}
      </div>
      {canRegister && r.supplierId === null && (
        <Alert variant="info">
          <p style={{ marginBottom: 12 }}>{r.issuerName} no está entre tus proveedores. Regístralo para poder registrar la compra.</p>
          {canCreateSupplier && (
            <LinkButton to="/suppliers/new" state={{ supplier: { name: r.issuerName, taxId: r.issuerTaxId }, returnTo: receivedPath(r.id) }}>
              Registrar proveedor
            </LinkButton>
          )}
        </Alert>
      )}
      <DetailList items={[
        { label: 'Proveedor', value: r.issuerName },
        { label: 'RNC o cédula', value: formatTaxId(r.issuerTaxId) },
        { label: 'e-NCF', value: r.ncf },
        { label: 'Fecha de la factura', value: formatBusinessDate(r.issueDate) },
        { label: 'Condición de pago', value: PAYMENT_CONDITION_LABELS[r.paymentCondition] },
        ...(r.dueDate ? [{ label: 'Vencimiento', value: formatBusinessDate(r.dueDate) }] : []),
        { label: 'Recibida', value: formatDateTime(r.receivedAt) },
        ...(r.respondedAt ? [{ label: 'Respondida', value: `${r.respondedBy} · ${formatDateTime(r.respondedAt)}` }] : []),
        ...(r.reason ? [{ label: 'Motivo del rechazo', value: r.reason }] : []),
        { label: 'Compra', value: r.purchase ? <Link to={`/purchases/${r.purchase.id}`}>{r.purchase.number}</Link> : 'Sin registrar' },
      ]} />
      <div className={styles.lines}>
        <DataTable caption="Artículos" columns={COLUMNS} rows={r.lines} rowKey={(l) => String(r.lines.indexOf(l))} />
      </div>
      <dl className={styles.totals} aria-label="Totales">
        <div><dt>Subtotal</dt><dd>{formatMoney(r.subtotal)}</dd></div>
        <div><dt>Descuentos</dt><dd>{formatMoney(r.discount)}</dd></div>
        <div><dt>ITBIS</dt><dd>{formatMoney(r.itbis)}</dd></div>
        {usedTaxes(r.taxes).map(({ name, label }) => <div key={name}><dt>{label}</dt><dd>{formatMoney(r.taxes[name])}</dd></div>)}
        <div className={styles.total}><dt>Total</dt><dd>{formatMoney(r.total)}</dd></div>
      </dl>
      <div className={styles.actions}>
        {r.status === 'PENDING' && canRespond && (
          <>
            {r.purchase === null && <Button variant="secondary" onClick={() => setAnswering('REJECTED')}>Rechazar</Button>}
            <Button variant="secondary" onClick={() => setAnswering('APPROVED')}>Aprobar</Button>
          </>
        )}
        {canRegister && r.supplierId !== null && canCreate && (
          <LinkButton variant="primary" to={`/purchases/new?received=${r.id}`}>Registrar compra</LinkButton>
        )}
      </div>
      {answering && <ResponseDialog companyId={companyId} invoice={r} decision={answering} onClose={() => setAnswering(null)} />}
    </Panel>
  )
}

type ResponseProps = { companyId: number; invoice: ReceivedInvoice; decision: ReceivedResponse['decision']; onClose: () => void }

function ResponseDialog({ companyId, invoice, decision, onClose }: ResponseProps) {
  const [respond, { isLoading, error }] = useRespondReceivedInvoiceMutation()
  const [reason, setReason] = useState('')
  const message = error ? getErrorMessage(error, { 409: ANSWERED }) : null
  const send = async (body: ReceivedResponse) => {
    const { data } = await respond({ companyId, id: invoice.id, body })
    if (data) onClose()
  }
  if (decision === 'APPROVED') {
    return (
      <ConfirmDialog open title="¿Aprobar la factura?" confirmLabel="Aprobar" loading={isLoading} error={message}
        description={<p>Se comunica a {invoice.issuerName} y a la DGII. No se puede deshacer.</p>}
        onConfirm={() => void send({ decision })} onCancel={onClose} />
    )
  }
  return (
    <Modal open title="Rechazar la factura" onClose={onClose} busy={isLoading}>
      <form onSubmit={(event) => { event.preventDefault(); void send({ decision, reason: reason.trim() }) }}>
        {message && <Alert variant="error">{message}</Alert>}
        <p>Se comunica a {invoice.issuerName} y a la DGII. No se puede deshacer.</p>
        <TextAreaField label="Motivo" required rows={3} maxLength={REASON_MAX} value={reason} placeholder="Ej.: no recibimos la mercancía"
          onChange={(event) => setReason(event.target.value)} />
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>Cancelar</Button>
          <Button type="submit" variant="danger" loading={isLoading} disabled={reason.trim() === ''}>Rechazar</Button>
        </Actions>
      </form>
    </Modal>
  )
}
