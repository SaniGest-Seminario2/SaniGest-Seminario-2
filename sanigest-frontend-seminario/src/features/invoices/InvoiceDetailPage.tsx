import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { quotePath } from '@/features/quotes/model/types'
import { recurringPath } from '@/features/recurring-invoices/model/types'
import { useCashPaymentItems } from '@/features/shared-ledger/useCashPaymentItems'
import { useGetCompanyQuery } from '@/features/team/api/teamApi'
import { Indicators } from '@/shared/components/Indicators'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useGetInvoiceQuery } from './api/invoicesApi'
import { CREDIT_NOTE_TITLE, CreditNoteModal } from './CreditNoteModal'
import { CreditNotesSection } from './CreditNotesSection'
import { DocumentHeader, DocumentLines, DocumentTotals } from './DocumentParts'
import { ElectronicSection } from './ElectronicSection'
import { InvoicesGuard } from './InvoicesGuard'
import { INVOICES_TITLE } from './InvoicesListPage'
import { RECEIPT_TITLE, ReceiptModal } from './Receipt'
import { InvoiceStatusBadge } from './InvoiceStatusBadge'
import { withheldIndicators } from '@/features/shared-ledger/model/withholding'
import { canBeCredited, creditNotePath, isAnnulled } from './model/creditNotes'
import { useInvoicesAccess } from './model/invoicesAccess'
import { DOCUMENT_TITLES, INCOME_TYPE_LABELS, PAYMENT_CONDITION_LABELS, RECEIPT_TYPE_LABELS, type InvoiceDetail } from './model/types'
import styles from './InvoiceDetailPage.module.css'

export const NCF_PENDING = 'Se asigna al emitir'
export const DRAFT_NOTE = 'Este borrador aún no tiene NCF ni genera cuentas por cobrar.'

export function InvoiceDetailRoute() {
  const { invoiceId = '' } = useParams()
  return <InvoicesGuard need="read"><InvoiceDetailPage key={invoiceId} id={invoiceId} /></InvoicesGuard>
}

/** Ficha de una factura. Los importes son los que devuelve el servidor. */
function InvoiceDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  // Desde Ventas se vuelve a ese listado, con sus filtros.
  const salesPath = listPathFrom(state, '/sales')
  const fromSales = salesPath !== '/sales' || (state as Partial<FromList> | null)?.from === '/sales'
  const listPath = fromSales ? salesPath : listPathFrom(state, '/invoices')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <div className={styles.screenOnly}>
        <PageHeader nested title={INVOICES_TITLE} />
      </div>
      {saved && <Alert variant="success">Factura guardada</Alert>}
      {data && !error
        ? <InvoiceCard invoice={data} listPath={listPath} backLabel={fromSales ? BACK_TO_SALES : undefined} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Esta factura no existe o ya no está disponible." />}
    </>
  )
}

/**
 * Quién emite la factura, solo en la impresa. Las que no lo guardaron (borradores y emitidas antes de guardarlo)
 * muestran los datos actuales de la empresa.
 */
function Issuer({ invoice: i }: { invoice: InvoiceDetail }) {
  const { data: company } = useGetCompanyQuery(i.companyId, { skip: i.issuerName !== null })
  const title = i.status === 'DRAFT' ? null : `${DOCUMENT_TITLES[i.receiptType]}${i.electronic ? ' Electrónica' : ''}`
  return i.issuerName === null
    ? <DocumentHeader title={title} name={company?.name} taxId={company?.taxId} details={company} />
    : <DocumentHeader title={title} name={i.issuerName} taxId={i.issuerTaxId} details={i.issuer} />
}

/** Mismo texto que la ficha de una venta (`features/sales/SaleDetailPage.tsx`). */
export const BACK_TO_SALES = 'Volver a ventas'

function InvoiceCard({ invoice: i, listPath, backLabel = 'Volver al listado' }: { invoice: InvoiceDetail; listPath: string; backLabel?: string }) {
  const [crediting, setCrediting] = useState(false)
  const [receipt, setReceipt] = useState(false)
  const navigate = useNavigate()
  const { canUpdate, canResend, canCredit, createBlockedReason } = useInvoicesAccess()
  const paymentItems = useCashPaymentItems(i)
  const from: FromList = { from: listPath }
  const isDraft = i.status === 'DRAFT'
  const credited = toCents(i.credited) > 0n
  return (
    <Panel as="article" className={styles.panel}>
      <Issuer invoice={i} />
      <BackLink to={listPath}>{backLabel}</BackLink>
      <div className={styles.header}>
        <h2>{i.number} · {i.customerName}</h2>
      </div>
      <div className={styles.status}>
        <InvoiceStatusBadge status={i.status} paymentStatus={i.paymentStatus} annulled={isAnnulled({ credited: i.credited, total: i.totals.total })} />
        {isDraft && <span>{DRAFT_NOTE}</span>}
      </div>
      {i.electronic && <ElectronicSection invoice={i} electronic={i.electronic} canResend={canResend} />}
      <Indicators items={[
        { label: 'Total', value: formatMoney(i.totals.total) },
        ...(credited ? [{ label: 'Acreditado', value: formatMoney(i.credited) }] : []),
        { label: 'Cobrado', value: formatMoney(isDraft ? '0.00' : subtractMoney(subtractMoney(i.totals.total, i.credited), i.balance)) },
        ...withheldIndicators(i),
        { label: 'Pendiente', value: formatMoney(i.balance) },
      ]} />
      <div className={styles.content}>
        <DetailList items={[
          { label: 'Tipo de comprobante', value: RECEIPT_TYPE_LABELS[i.receiptType] },
          { label: i.electronic ? 'e-NCF' : 'NCF', value: i.ncf ?? NCF_PENDING },
          ...(i.ncfExpiresOn ? [{ label: 'Vencimiento de la secuencia', value: formatBusinessDate(i.ncfExpiresOn) }] : []),
          { label: 'Cliente', value: i.customerTaxId ? `${i.customerName} · RNC/Cédula ${formatTaxId(i.customerTaxId)}` : i.customerName },
          { label: 'Condición de pago', value: PAYMENT_CONDITION_LABELS[i.paymentCondition] },
          ...paymentItems,
          { label: 'Fecha de emisión', value: formatBusinessDate(i.issueDate) },
          { label: 'Fecha de vencimiento', value: i.dueDate && formatBusinessDate(i.dueDate) },
          ...(i.incomeType === 'OPERATIONS' ? [] : [{ label: 'Tipo de ingreso', value: INCOME_TYPE_LABELS[i.incomeType] }]),
          ...(i.quote ? [{ label: 'Cotización', value: <Link to={quotePath(i.quote.id)}>{i.quote.number}</Link> }] : []),
          ...(i.recurringInvoiceId ? [{ label: 'Origen', value: <Link to={recurringPath(i.recurringInvoiceId)}>Factura recurrente</Link> }] : []),
          { label: 'Observaciones', value: i.notes },
        ]} />
        <DocumentLines lines={i.lines} />
        <DocumentTotals lines={i.lines} totals={i.totals} taxes={i.taxes} totalLabel="Total de la factura" />
        {credited && <div className={styles.screenOnly}><CreditNotesSection invoice={i} /></div>}
      </div>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>Imprimir</Button>
        {!isDraft && <Button variant="secondary" onClick={() => setReceipt(true)}>{RECEIPT_TITLE}</Button>}
        {canCredit && canBeCredited(i) && <Button variant="secondary" onClick={() => setCrediting(true)}>{CREDIT_NOTE_TITLE}</Button>}
        {isDraft && canUpdate && <LinkButton variant="primary" to={`/invoices/${i.id}/edit`} state={from}>Editar</LinkButton>}
        {isDraft && createBlockedReason && <p role="note">{createBlockedReason}</p>}
      </div>
      <ReceiptModal open={receipt} invoice={i} onClose={() => setReceipt(false)} />
      <CreditNoteModal open={crediting} invoice={i} onClose={() => setCrediting(false)}
        onIssued={(note) => void navigate(creditNotePath(note), { state: { saved: true } })} />
    </Panel>
  )
}
