import { useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { Indicators } from '@/components/common/Indicators'
import { RecordStatus } from '@/components/common/RecordStatus'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/hooks/common/usePrintTranslator'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { subtractMoney, toCents } from '@/shared/lib/decimal'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { Alert, BackLink, Button, DetailList, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useGetCreditNotesQuery, useResendCreditNoteMutation } from '@/apis/invoices/invoicesApi'
import { ElectronicPanel } from '@/components/invoices/ElectronicSection'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { INVOICES_TITLE } from '@/constants/invoices'
import { DocumentHeader, DocumentLines, DocumentTotals } from '@/components/invoices/DocumentParts'
import { hasItbis, ITBIS_DAYS, type CreditNote } from '@/services/invoices/creditNotes'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { CREDIT_NOTE_DOCUMENT, ELECTRONIC_CREDIT_NOTE_DOCUMENT } from '@/services/invoices/printedTexts'
import { isWaiting, POLL_MS } from '@/types/invoices'
import styles from '@/components/invoices/InvoiceDetailPage.module.css'

const t = translator('invoices')
const common = translator('common')


export function CreditNoteRoute() {
  const { invoiceId = '', noteId = '' } = useParams()
  return <InvoicesGuard need="read"><CreditNotePage key={noteId} invoiceId={invoiceId} noteId={noteId} /></InvoicesGuard>
}

/** Printable record of a credit note. */
function CreditNotePage({ invoiceId, noteId }: { invoiceId: string; noteId: string }) {
  const companyId = useActiveCompanyId() as number
  const key = { companyId, id: invoiceId }
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetCreditNotesQuery(key, { refetchOnMountOrArgChange: true })
  const note = data?.find((n) => n.id === noteId)
  // The DGII's response arrives in the background.
  useGetCreditNotesQuery(key, { pollingInterval: note?.electronic && isWaiting(note.electronic) ? POLL_MS : 0 })
  const listPath = `/invoices/${invoiceId}`
  return (
    <>
      <div className={styles.screenOnly}><PageHeader nested title={INVOICES_TITLE} /></div>
      {saved && <Alert variant="success">{t('creditNoteIssued')}</Alert>}
      {note && <NoteCard note={note} companyId={companyId} invoicePath={listPath} />}
      {!note && (data && !isFetching
        ? <Alert variant="error"><p>{t('creditNoteNotFound')}</p><LinkButton to={listPath}>{t('backToInvoice')}</LinkButton></Alert>
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('notFound')} />)}
    </>
  )
}


function NoteCard({ note: n, companyId, invoicePath }: { note: CreditNote; companyId: number; invoicePath: string }) {
  const doc = usePrintTranslator('documents', { taxDocument: true })
  const { canResend } = useInvoicesAccess()
  const [resend, { isLoading, error }] = useResendCreditNoteMutation()
  const refunds = toCents(n.refunded) > 0n
  const { data: accounts } = useGetMoneyAccountsQuery({ companyId }, { skip: !refunds })
  const refund = [n.refundMethod && doc(`method_${n.refundMethod}`), accounts?.find((a) => a.id === n.refundAccount)?.name, n.refundReference]
  return (
    <Panel as="article" className={styles.panel}>
      <DocumentHeader title={n.electronic ? ELECTRONIC_CREDIT_NOTE_DOCUMENT : CREDIT_NOTE_DOCUMENT} name={n.issuerName} taxId={n.issuerTaxId} details={n.issuer} />
      <BackLink to={invoicePath}>{t('backToInvoice')}</BackLink>
      <div className={styles.header}>
        <h2>{doc('creditNoteHeading', { number: n.number, customer: n.customerName })}</h2>
      </div>
      <div className={styles.status} />
      {n.electronic && (
        <ElectronicPanel electronic={n.electronic} document="creditNote" error={error} loading={isLoading}
          resendHint={t('resendNoteHint')}
          onResend={canResend ? () => void resend({ companyId, id: n.invoiceId, creditNoteId: n.id }) : undefined} />
      )}
      <Indicators items={[
        { label: doc('noteTotal'), value: formatMoney(n.totals.total) },
        { label: doc('balanceReduced'), value: formatMoney(subtractMoney(n.totals.total, n.refunded)) },
        { label: doc('refunded'), value: formatMoney(n.refunded) },
      ]} />
      <div className={styles.content}>
        <DetailList empty={doc('noData')} items={[
          { label: n.electronic ? 'e-NCF' : 'NCF', value: n.ncf },
          { label: doc('modifiedNcf'), value: `${n.invoiceNcf} · ${n.invoiceNumber}` },
          { label: doc('customer'), value: n.customerTaxId ? doc('customerWithTaxId', { name: n.customerName, taxId: formatTaxId(n.customerTaxId) }) : n.customerName },
          { label: doc('issueDate'), value: formatBusinessDate(n.issueDate) },
          { label: doc('reason'), value: n.reason },
          ...(n.itbisExcluded && hasItbis(n.lines) ? [{ label: 'ITBIS', value: doc('itbisNotReturned', { days: ITBIS_DAYS }) }] : []),
          { label: doc('inventory'), value: n.restocked ? doc('restocked') : doc('notRestocked') },
          ...(refunds ? [{ label: doc('refund'), value: refund.filter(Boolean).join(' · ') }] : []),
          { label: doc('issuedBy'), value: n.createdBy },
        ]} />
        <DocumentLines taxDocument caption={doc('creditedItems')} lines={n.lines} />
        <DocumentTotals taxDocument lines={n.lines} totals={n.totals} taxes={n.taxes} totalLabel={doc('noteTotal')} />
      </div>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>{common('print')}</Button>
      </div>
    </Panel>
  )
}
