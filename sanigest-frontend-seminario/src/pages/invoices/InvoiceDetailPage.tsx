import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { RecordWithHistory } from '@/components/audit/RecordWithHistory'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { quotePath, recurringPath } from '@/services/invoices/paths'
import { useCashPaymentItems } from '@/hooks/shared-ledger/useCashPaymentItems'
import { useGetCompanyQuery } from '@/apis/team/teamApi'
import { Indicators } from '@/components/common/Indicators'
import { RecordStatus } from '@/components/common/RecordStatus'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, DetailList, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useGetInvoiceQuery } from '@/apis/invoices/invoicesApi'
import { BACK_TO_SALES, CREDIT_NOTE_TITLE, INVOICES_TITLE, RECEIPT_TITLE } from '@/constants/invoices'
import { CreditNoteModal } from '@/components/invoices/CreditNoteModal'
import { CreditNotesSection } from '@/components/invoices/CreditNotesSection'
import { DocumentHeader, DocumentLines, DocumentTotals } from '@/components/invoices/DocumentParts'
import { ElectronicSection } from '@/components/invoices/ElectronicSection'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { ReceiptModal } from '@/components/invoices/ReceiptModal'
import { InvoiceStatusBadge } from '@/components/invoices/InvoiceStatusBadge'
import { withheldIndicators } from '@/services/shared-ledger/withholding'
import { translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { canBeCredited, creditNotePath, isAnnulled } from '@/services/invoices/creditNotes'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { documentTitle } from '@/services/invoices/printedTexts'
import type { InvoiceDetail } from '@/types/invoices'
import styles from '@/components/invoices/InvoiceDetailPage.module.css'

const t = translator('invoices')
const common = translator('common')
const inventory = translator('inventory')


export function InvoiceDetailRoute() {
  const { invoiceId = '' } = useParams()
  return <InvoicesGuard need="read"><InvoiceDetailPage key={invoiceId} id={invoiceId} /></InvoicesGuard>
}

/** An invoice's record. The amounts are the ones the server returns. */
function InvoiceDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  // From Ventas it returns to that list, with its filters.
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
      {saved && <Alert variant="success">{t('saved')}</Alert>}
      {data && !error
        ? <InvoiceCard invoice={data} listPath={listPath} backLabel={fromSales ? BACK_TO_SALES : undefined} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('notFound')} />}
    </>
  )
}

/**
 * Who issues the invoice, only on the printed one. Those that did not store it (drafts and those issued before
 * it was stored) show the company's current data.
 */
function InvoiceIssuer({ invoice: receivedInvoice }: { invoice: InvoiceDetail }) {
  const { data: company } = useGetCompanyQuery(receivedInvoice.companyId, { skip: receivedInvoice.issuerName !== null })
  const title = receivedInvoice.status === 'DRAFT' ? null : documentTitle(receivedInvoice)
  return receivedInvoice.issuerName === null
    ? <DocumentHeader title={title} name={company?.name} taxId={company?.taxId} details={company} />
    : <DocumentHeader title={title} name={receivedInvoice.issuerName} taxId={receivedInvoice.issuerTaxId} details={receivedInvoice.issuer} />
}

function InvoiceCard({ invoice: receivedInvoice, listPath, backLabel }: { invoice: InvoiceDetail; listPath: string; backLabel?: string }) {
  const doc = usePrintTranslator('documents', { taxDocument: true })
  const [crediting, setCrediting] = useState(false)
  const [receipt, setReceipt] = useState(false)
  const navigate = useNavigate()
  const { canUpdate, canResend, canCredit, createBlockedReason } = useInvoicesAccess()
  const paymentItems = useCashPaymentItems(receivedInvoice, { taxDocument: true })
  const { several, nameOf } = useWarehouses(receivedInvoice.companyId)
  const from: FromList = { from: listPath }
  const isDraft = receivedInvoice.status === 'DRAFT'
  const credited = toCents(receivedInvoice.credited) > 0n
  return (
    <Panel as="article" className={styles.panel}>
      <InvoiceIssuer invoice={receivedInvoice} />
      <BackLink to={listPath}>{backLabel}</BackLink>
      <div className={styles.header}>
        <h2>{receivedInvoice.number} · {receivedInvoice.customerName}</h2>
      </div>
      <div className={styles.status}>
        <InvoiceStatusBadge status={receivedInvoice.status} paymentStatus={receivedInvoice.paymentStatus} annulled={isAnnulled({ credited: receivedInvoice.credited, total: receivedInvoice.totals.total })} doc={doc} />
        {isDraft && <span>{doc('draftNote')}</span>}
      </div>
      {receivedInvoice.electronic && <ElectronicSection invoice={receivedInvoice} electronic={receivedInvoice.electronic} canResend={canResend} />}
      <Indicators items={[
        { label: doc('total'), value: formatMoney(receivedInvoice.totals.total) },
        ...(credited ? [{ label: doc('credited'), value: formatMoney(receivedInvoice.credited) }] : []),
        { label: doc('collected'), value: formatMoney(isDraft ? '0.00' : subtractMoney(subtractMoney(receivedInvoice.totals.total, receivedInvoice.credited), receivedInvoice.balance)) },
        ...withheldIndicators(receivedInvoice, doc),
        { label: doc('outstanding'), value: formatMoney(receivedInvoice.balance) },
      ]} />
      <RecordWithHistory companyId={receivedInvoice.companyId} documentType="SALES_INVOICE" documentId={receivedInvoice.id}>
        <div className={styles.content}>
          <DetailList empty={doc('noData')} items={[
            { label: doc('receiptType'), value: doc(`receiptType_${receivedInvoice.receiptType}`) },
            { label: receivedInvoice.electronic ? 'e-NCF' : 'NCF', value: receivedInvoice.ncf ?? doc('ncfPending') },
            ...(receivedInvoice.ncfExpiresOn ? [{ label: doc('sequenceExpiry'), value: formatBusinessDate(receivedInvoice.ncfExpiresOn) }] : []),
            { label: doc('customer'), value: receivedInvoice.customerTaxId ? doc('customerWithTaxId', { name: receivedInvoice.customerName, taxId: formatTaxId(receivedInvoice.customerTaxId) }) : receivedInvoice.customerName },
            { label: doc('paymentCondition'), value: doc(`condition_${receivedInvoice.paymentCondition}`) },
            ...paymentItems,
            { label: doc('issueDate'), value: formatBusinessDate(receivedInvoice.issueDate) },
            { label: doc('dueDate'), value: receivedInvoice.dueDate && formatBusinessDate(receivedInvoice.dueDate) },
            ...(receivedInvoice.incomeType === 'OPERATIONS' ? [] : [{ label: doc('incomeType'), value: doc(`income_${receivedInvoice.incomeType}`) }]),
            ...(receivedInvoice.quote ? [{ label: doc('quote'), value: <Link to={quotePath(receivedInvoice.quote.id)}>{receivedInvoice.quote.number}</Link> }] : []),
            ...(receivedInvoice.recurringInvoiceId ? [{ label: doc('origin'), value: <Link to={recurringPath(receivedInvoice.recurringInvoiceId)}>{doc('recurringInvoice')}</Link> }] : []),
            { label: doc('remarks'), value: receivedInvoice.notes },
          ]} />
          {/* For whoever works with it, not for the customer: it is not printed. */}
          {several && receivedInvoice.warehouseId && <p className={styles.screenOnly}>{inventory('goodsFrom')}: {nameOf(receivedInvoice.warehouseId)}</p>}
          <DocumentLines taxDocument lines={receivedInvoice.lines} />
          <DocumentTotals taxDocument lines={receivedInvoice.lines} totals={receivedInvoice.totals} taxes={receivedInvoice.taxes} totalLabel={doc('invoiceTotal')} />
          {credited && <div className={styles.screenOnly}><CreditNotesSection invoice={receivedInvoice} /></div>}
        </div>
      </RecordWithHistory>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>{common('print')}</Button>
        {!isDraft && <Button variant="secondary" onClick={() => setReceipt(true)}>{RECEIPT_TITLE}</Button>}
        {canCredit && canBeCredited(receivedInvoice) && <Button variant="secondary" onClick={() => setCrediting(true)}>{CREDIT_NOTE_TITLE}</Button>}
        {isDraft && canUpdate && <LinkButton variant="primary" to={`/invoices/${receivedInvoice.id}/edit`} state={from}>{common('edit')}</LinkButton>}
        {isDraft && createBlockedReason && <p role="note">{createBlockedReason}</p>}
      </div>
      <ReceiptModal open={receipt} invoice={receivedInvoice} onClose={() => setReceipt(false)} />
      <CreditNoteModal open={crediting} invoice={receivedInvoice} onClose={() => setCrediting(false)}
        onIssued={(note) => void navigate(creditNotePath(note), { state: { saved: true } })} />
    </Panel>
  )
}
