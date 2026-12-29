import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { QUOTE_DOCUMENT } from '@/features/invoices/model/printedTexts'
import { DocumentHeader, DocumentLines, DocumentTotals } from '@/features/invoices/DocumentParts'
import styles from '@/features/invoices/InvoiceDetailPage.module.css'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { useGetCompanyQuery } from '@/features/team/api/teamApi'
import { getErrorMessage, isUncertainWrite } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { translator } from '@/shared/i18n'
import { usePrintTranslator } from '@/shared/i18n/usePrintTranslator'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, ConfirmDialog, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useChangeQuoteStatusMutation, useConvertQuoteMutation, useGetQuoteQuery } from './api/quotesApi'
import { CONVERT_NOTE, EXPIRED_NOTE, CHANGED, QUOTE_NOT_FOUND, QUOTES_TITLE } from './model/texts'
import { isEditable, quotePath, QUOTES_PATH, type QuoteDetail } from './model/types'
import { QuoteStatusBadge } from './QuoteStatusBadge'

const t = translator('quotes')
const common = translator('common')
const UNCERTAIN = t('convertUncertain')

export function QuoteDetailRoute() {
  const { quoteId = '' } = useParams()
  return <InvoicesGuard need="read"><QuoteDetailPage key={quoteId} id={quoteId} /></InvoicesGuard>
}

function QuoteDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, QUOTES_PATH)
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetQuoteQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <div className={styles.screenOnly}>
        <PageHeader nested title={QUOTES_TITLE} />
      </div>
      {saved && <Alert variant="success">{t('saved')}</Alert>}
      {data && !error
        ? <QuoteCard quote={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={QUOTE_NOT_FOUND} />}
    </>
  )
}

function QuoteCard({ quote: q, listPath }: { quote: QuoteDetail; listPath: string }) {
  const doc = usePrintTranslator('documents')
  const navigate = useNavigate()
  const { canUpdate } = useInvoicesAccess()
  const { data: company } = useGetCompanyQuery(q.companyId)
  const [convert, converting] = useConvertQuoteMutation()
  const [changeStatus, changing] = useChangeQuoteStatusMutation()
  const [confirming, setConfirming] = useState(false)
  const [problem, setProblem] = useState<string | null>(null)
  const key = { companyId: q.companyId, id: q.id, version: q.version }
  const explain = (error: unknown) => setProblem(isUncertainWrite(error) ? UNCERTAIN : getErrorMessage(error, { 409: CHANGED }))

  async function toInvoice() {
    setProblem(null)
    try {
      const { invoice } = await convert(key).unwrap()
      if (invoice) void navigate(`/invoices/${invoice.id}/edit`)
    } catch (error) {
      setConfirming(false)
      explain(error)
    }
  }
  async function setStatus(status: 'OPEN' | 'REJECTED') {
    setProblem(null)
    try {
      await changeStatus({ ...key, status }).unwrap()
    } catch (error) {
      explain(error)
    }
  }

  return (
    <Panel as="article" className={styles.panel}>
      {problem && <Alert variant="error">{problem}</Alert>}
      <DocumentHeader title={QUOTE_DOCUMENT} name={company?.name} taxId={company?.taxId} details={company} />
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{q.number} · {q.customerName}</h2>
      </div>
      <div className={`${styles.status} ${styles.screenOnly}`}>
        <QuoteStatusBadge status={q.status} />
        {q.status === 'EXPIRED' && <span>{EXPIRED_NOTE}</span>}
        {q.invoice && <span>{t('convertedInto')} <Link to={`/invoices/${q.invoice.id}`}>{q.invoice.number}</Link></span>}
      </div>
      <div className={styles.content}>
        <DetailList empty={doc('noData')} items={[
          { label: doc('customer'), value: q.customerTaxId ? doc('customerWithTaxId', { name: q.customerName, taxId: formatTaxId(q.customerTaxId) }) : q.customerName },
          { label: doc('date'), value: formatBusinessDate(q.issueDate) },
          { label: doc('validUntil'), value: formatBusinessDate(q.validUntil) },
          { label: doc('remarks'), value: q.notes },
        ]} />
        <DocumentLines lines={q.lines} />
        <DocumentTotals lines={q.lines} totals={q.totals} totalLabel={doc('quoteTotal')} />
        <p>{doc('notFiscal')}</p>
      </div>
      <div className={`${styles.actions} ${styles.screenOnly}`}>
        <Button variant="secondary" onClick={() => window.print()}>{common('print')}</Button>
        {canUpdate && q.status === 'REJECTED' && (
          <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('OPEN')}>{t('reopen')}</Button>
        )}
        {canUpdate && isEditable(q) && (
          <>
            <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('REJECTED')}>{t('markRejected')}</Button>
            <LinkButton variant={q.status === 'EXPIRED' ? 'primary' : undefined} to={`${quotePath(q.id)}/edit`} state={{ from: listPath }}>{common('edit')}</LinkButton>
          </>
        )}
        {canUpdate && q.status === 'OPEN' && <Button onClick={() => setConfirming(true)}>{t('convert')}</Button>}
      </div>
      <ConfirmDialog open={confirming} title={t('confirmConvert')} confirmLabel={t('createDraft')} description={<p>{CONVERT_NOTE}</p>}
        loading={converting.isLoading} onConfirm={() => void toInvoice()} onCancel={() => setConfirming(false)} />
    </Panel>
  )
}
