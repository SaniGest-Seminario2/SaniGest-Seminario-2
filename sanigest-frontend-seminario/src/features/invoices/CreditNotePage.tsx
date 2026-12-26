import { useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetMoneyAccountsQuery } from '@/features/movements/api/movementsApi'
import { PRODUCT_UNIT_LABELS } from '@/features/products/model/types'
import { PAYMENT_METHOD_LABELS } from '@/features/shared-ledger/model/types'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DataTable, DetailList, LinkButton, PageHeader, Panel, type Column } from '@/shared/ui'
import { useGetCreditNotesQuery, useResendCreditNoteMutation } from './api/invoicesApi'
import { ElectronicPanel } from './ElectronicSection'
import { InvoicesGuard } from './InvoicesGuard'
import { INVOICES_DESCRIPTION, INVOICES_TITLE } from './InvoicesListPage'
import { DocumentHeader, DocumentTotals } from './DocumentParts'
import { hasItbis, ITBIS_DAYS, type CreditNote, type CreditNoteLine } from './model/creditNotes'
import { useInvoicesAccess } from './model/invoicesAccess'
import { itbisLabel } from './model/taxBreakdown'
import { isWaiting, POLL_MS } from './model/types'
import styles from './InvoiceDetailPage.module.css'

/** La DGII no permite devolverlo pasado ese plazo. */
export const ITBIS_NOT_RETURNED = `No se devuelve: la factura tenía más de ${ITBIS_DAYS} días`
export const NOTE_NO_FISCAL_VALUE = 'Nota de crédito de prueba, sin validez fiscal'

export function CreditNoteRoute() {
  const { invoiceId = '', noteId = '' } = useParams()
  return <InvoicesGuard need="read"><CreditNotePage key={noteId} invoiceId={invoiceId} noteId={noteId} /></InvoicesGuard>
}

/** Ficha imprimible de una nota de crédito. */
function CreditNotePage({ invoiceId, noteId }: { invoiceId: string; noteId: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const key = { companyId, id: invoiceId }
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetCreditNotesQuery(key, { refetchOnMountOrArgChange: true })
  const note = data?.find((n) => n.id === noteId)
  // La respuesta de la DGII llega en segundo plano.
  useGetCreditNotesQuery(key, { pollingInterval: note?.electronic && isWaiting(note.electronic) ? POLL_MS : 0 })
  const listPath = `/invoices/${invoiceId}`
  return (
    <>
      <div className={styles.screenOnly}><PageHeader title={INVOICES_TITLE} description={INVOICES_DESCRIPTION} /></div>
      {saved && <Alert variant="success">Nota de crédito emitida</Alert>}
      {note && <NoteCard note={note} companyId={companyId} invoicePath={listPath} />}
      {!note && (data && !isFetching
        ? <Alert variant="error"><p>Esta nota de crédito no existe.</p><LinkButton to={listPath}>Volver a la factura</LinkButton></Alert>
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Esta factura no existe o ya no está disponible." />)}
    </>
  )
}

const COLUMNS: readonly Column<CreditNoteLine>[] = [
  { key: 'item', header: 'Producto o servicio', render: (l) => l.productName },
  { key: 'quantity', header: 'Cantidad', render: (l) => formatQuantity(l.quantity) },
  { key: 'unit', header: 'Unidad', render: (l) => (l.unit ? PRODUCT_UNIT_LABELS[l.unit] : '—') },
  { key: 'unitPrice', header: 'Precio unitario', render: (l) => formatMoney(l.unitPrice) },
  { key: 'discount', header: 'Descuento', render: (l) => `${trimPercent(l.discountPercent)}%` },
  { key: 'rate', header: 'ITBIS', render: (l) => `${itbisLabel(l)} · ${formatMoney(l.itbis)}` },
  { key: 'total', header: 'Total', render: (l) => formatMoney(l.total) },
]

function NoteCard({ note: n, companyId, invoicePath }: { note: CreditNote; companyId: number; invoicePath: string }) {
  const { canResend } = useInvoicesAccess()
  const [resend, { isLoading, error }] = useResendCreditNoteMutation()
  const refunds = toCents(n.refunded) > 0n
  const { data: accounts } = useGetMoneyAccountsQuery({ companyId }, { skip: !refunds })
  const refund = [n.refundMethod && PAYMENT_METHOD_LABELS[n.refundMethod], accounts?.find((a) => a.id === n.refundAccount)?.name, n.refundReference]
  return (
    <Panel as="article" className={styles.panel}>
      <DocumentHeader title={n.electronic ? 'Nota de Crédito Electrónica' : 'Nota de Crédito'} name={n.issuerName} taxId={n.issuerTaxId} details={n.issuer} />
      <div className={styles.header}>
        <h2>Nota de crédito {n.number} · {n.customerName}</h2>
        <LinkButton to={invoicePath} className={styles.screenOnly}>Volver a la factura</LinkButton>
      </div>
      <div className={styles.status} />
      {n.electronic && (
        <ElectronicPanel electronic={n.electronic} document="nota de crédito" noFiscalValue={NOTE_NO_FISCAL_VALUE} error={error} loading={isLoading}
          resendHint="Se enviará con un e-NCF nuevo. La devolución y el saldo no se repiten."
          onResend={canResend ? () => void resend({ companyId, id: n.invoiceId, creditNoteId: n.id }) : undefined} />
      )}
      <Indicators items={[
        { label: 'Total de la nota', value: formatMoney(n.totals.total) },
        { label: 'Bajó el saldo', value: formatMoney(subtractMoney(n.totals.total, n.refunded)) },
        { label: 'Devuelto al cliente', value: formatMoney(n.refunded) },
      ]} />
      <div className={styles.content}>
        <DetailList items={[
          { label: n.electronic ? 'e-NCF' : 'NCF', value: n.ncf },
          { label: 'NCF modificado', value: `${n.invoiceNcf} · ${n.invoiceNumber}` },
          { label: 'Cliente', value: n.customerTaxId ? `${n.customerName} · RNC/Cédula ${formatTaxId(n.customerTaxId)}` : n.customerName },
          { label: 'Fecha de emisión', value: formatBusinessDate(n.issueDate) },
          { label: 'Motivo', value: n.reason },
          ...(n.itbisExcluded && hasItbis(n.lines) ? [{ label: 'ITBIS', value: ITBIS_NOT_RETURNED }] : []),
          { label: 'Inventario', value: n.restocked ? 'La mercancía volvió al inventario' : 'Sin devolución de mercancía' },
          ...(refunds ? [{ label: 'Devolución del dinero', value: refund.filter(Boolean).join(' · ') }] : []),
          { label: 'Emitida por', value: n.createdBy },
        ]} />
        <div className={styles.lines}>
          <DataTable caption="Productos y servicios acreditados" columns={COLUMNS} rows={n.lines} rowKey={(l) => String(l.line)} />
        </div>
        <DocumentTotals lines={n.lines} totals={n.totals} taxes={n.taxes} totalLabel="Total de la nota" />
      </div>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>Imprimir</Button>
      </div>
    </Panel>
  )
}
