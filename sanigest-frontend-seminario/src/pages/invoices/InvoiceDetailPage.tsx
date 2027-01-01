import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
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
import { ReceiptModal } from '@/components/invoices/Receipt'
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
function Issuer({ invoice: i }: { invoice: InvoiceDetail }) {
  const { data: company } = useGetCompanyQuery(i.companyId, { skip: i.issuerName !== null })
  const title = i.status === 'DRAFT' ? null : documentTitle(i)
  return i.issuerName === null
    ? <DocumentHeader title={title} name={company?.name} taxId={company?.taxId} details={company} />
    : <DocumentHeader title={title} name={i.issuerName} taxId={i.issuerTaxId} details={i.issuer} />
}

function InvoiceCard({ invoice: i, listPath, backLabel }: { invoice: InvoiceDetail; listPath: string; backLabel?: string }) {
  const doc = usePrintTranslator('documents', { taxDocument: true })
  const [crediting, setCrediting] = useState(false)
  const [receipt, setReceipt] = useState(false)
  const navigate = useNavigate()
  const { canUpdate, canResend, canCredit, createBlockedReason } = useInvoicesAccess()
  const paymentItems = useCashPaymentItems(i, doc)
  const { several, nameOf } = useWarehouses(i.companyId)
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
        <InvoiceStatusBadge status={i.status} paymentStatus={i.paymentStatus} annulled={isAnnulled({ credited: i.credited, total: i.totals.total })} doc={doc} />
        {isDraft && <span>{doc('draftNote')}</span>}
      </div>
      {i.electronic && <ElectronicSection invoice={i} electronic={i.electronic} canResend={canResend} />}
      <Indicators items={[
        { label: doc('total'), value: formatMoney(i.totals.total) },
        ...(credited ? [{ label: doc('credited'), value: formatMoney(i.credited) }] : []),
        { label: doc('collected'), value: formatMoney(isDraft ? '0.00' : subtractMoney(subtractMoney(i.totals.total, i.credited), i.balance)) },
        ...withheldIndicators(i, doc),
        { label: doc('outstanding'), value: formatMoney(i.balance) },
      ]} />
      <div className={styles.content}>
        <DetailList empty={doc('noData')} items={[
          { label: doc('receiptType'), value: doc(`receiptType_${i.receiptType}`) },
          { label: i.electronic ? 'e-NCF' : 'NCF', value: i.ncf ?? doc('ncfPending') },
          ...(i.ncfExpiresOn ? [{ label: doc('sequenceExpiry'), value: formatBusinessDate(i.ncfExpiresOn) }] : []),
          { label: doc('customer'), value: i.customerTaxId ? doc('customerWithTaxId', { name: i.customerName, taxId: formatTaxId(i.customerTaxId) }) : i.customerName },
          { label: doc('paymentCondition'), value: doc(`condition_${i.paymentCondition}`) },
          ...paymentItems,
          { label: doc('issueDate'), value: formatBusinessDate(i.issueDate) },
          { label: doc('dueDate'), value: i.dueDate && formatBusinessDate(i.dueDate) },
          ...(i.incomeType === 'OPERATIONS' ? [] : [{ label: doc('incomeType'), value: doc(`income_${i.incomeType}`) }]),
          ...(i.quote ? [{ label: doc('quote'), value: <Link to={quotePath(i.quote.id)}>{i.quote.number}</Link> }] : []),
          ...(i.recurringInvoiceId ? [{ label: doc('origin'), value: <Link to={recurringPath(i.recurringInvoiceId)}>{doc('recurringInvoice')}</Link> }] : []),
          { label: doc('remarks'), value: i.notes },
        ]} />
        {/* For whoever works with it, not for the customer: it is not printed. */}
        {several && i.warehouseId && <p className={styles.screenOnly}>{inventory('goodsFrom')}: {nameOf(i.warehouseId)}</p>}
        <DocumentLines taxDocument lines={i.lines} />
        <DocumentTotals taxDocument lines={i.lines} totals={i.totals} taxes={i.taxes} totalLabel={doc('invoiceTotal')} />
        {credited && <div className={styles.screenOnly}><CreditNotesSection invoice={i} /></div>}
      </div>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>{common('print')}</Button>
        {!isDraft && <Button variant="secondary" onClick={() => setReceipt(true)}>{RECEIPT_TITLE}</Button>}
        {canCredit && canBeCredited(i) && <Button variant="secondary" onClick={() => setCrediting(true)}>{CREDIT_NOTE_TITLE}</Button>}
        {isDraft && canUpdate && <LinkButton variant="primary" to={`/invoices/${i.id}/edit`} state={from}>{common('edit')}</LinkButton>}
        {isDraft && createBlockedReason && <p role="note">{createBlockedReason}</p>}
      </div>
      <ReceiptModal open={receipt} invoice={i} onClose={() => setReceipt(false)} />
      <CreditNoteModal open={crediting} invoice={i} onClose={() => setCrediting(false)}
        onIssued={(note) => void navigate(creditNotePath(note), { state: { saved: true } })} />
    </Panel>
  )
}
