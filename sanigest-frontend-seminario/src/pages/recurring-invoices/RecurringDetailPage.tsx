import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { DocumentLines, DocumentTotals } from '@/components/invoices/DocumentParts'
import styles from '@/components/invoices/InvoiceDetailPage.module.css'
import { INCOME_TYPE_LABELS } from '@/types/invoices'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { getErrorMessage } from '@/errors/apiError'
import { RecordStatus } from '@/components/common/RecordStatus'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, DetailList, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useChangeRecurringInvoiceStatusMutation, useGetRecurringInvoiceQuery } from '@/apis/recurring-invoices/recurringInvoicesApi'
import { CHANGED, RECURRING_NOT_FOUND, RECURRING_TITLE } from '@/constants/recurringInvoices'
import { FREQUENCY_LABELS, STATUS_NOTES, type RecurringDetail } from '@/types/recurringInvoices'
import { RECURRING_PATH, recurringPath } from '@/services/invoices/paths'
import { RecurringStatusBadge } from '@/components/recurring-invoices/RecurringStatusBadge'

const t = translator('recurring')
const common = translator('common')
const doc = translator('documents')

export function RecurringDetailRoute() {
  const { recurringId = '' } = useParams()
  return <InvoicesGuard need="read"><RecurringDetailPage key={recurringId} id={recurringId} /></InvoicesGuard>
}

function RecurringDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, RECURRING_PATH)
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetRecurringInvoiceQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={RECURRING_TITLE} />
      {saved && <Alert variant="success">{t('saved')}</Alert>}
      {data && !error
        ? <RecurringCard recurring={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()} notFoundText={RECURRING_NOT_FOUND} />}
    </>
  )
}

function RecurringCard({ recurring: r, listPath }: { recurring: RecurringDetail; listPath: string }) {
  const { canUpdate } = useInvoicesAccess()
  const [changeStatus, changing] = useChangeRecurringInvoiceStatusMutation()
  const [problem, setProblem] = useState<string | null>(null)

  async function setStatus(status: 'ACTIVE' | 'PAUSED') {
    setProblem(null)
    try {
      await changeStatus({ companyId: r.companyId, id: r.id, version: r.version, status }).unwrap()
    } catch (error) {
      setProblem(getErrorMessage(error, { 409: CHANGED }))
    }
  }

  return (
    <Panel as="article" className={styles.panel}>
      {problem && <Alert variant="error">{problem}</Alert>}
      <BackLink to={listPath} />
      <div className={styles.header}>
        <h2>{r.customerName}</h2>
      </div>
      <div className={styles.status}>
        <RecurringStatusBadge status={r.status} />
        <span>{STATUS_NOTES[r.status]}</span>
      </div>
      <div className={styles.content}>
        <DetailList items={[
          { label: doc('customer'), value: r.customerTaxId ? doc('customerWithTaxId', { name: r.customerName, taxId: formatTaxId(r.customerTaxId) }) : r.customerName },
          { label: t('frequency'), value: FREQUENCY_LABELS[r.frequency] },
          { label: t('nextInvoice'), value: r.status === 'ACTIVE' ? formatBusinessDate(r.nextDate) : '—' },
          { label: t('endDate'), value: r.endDate ? formatBusinessDate(r.endDate) : t('noEnd') },
          { label: doc('paymentCondition'), value: r.creditDays > 0 ? t('creditFor', { count: r.creditDays }) : doc('condition_CASH') },
          { label: doc('incomeType'), value: INCOME_TYPE_LABELS[r.incomeType] },
          { label: t('lastInvoice'), value: r.lastInvoice && <Link to={`/invoices/${r.lastInvoice.id}`}>{r.lastInvoice.number}</Link> },
          { label: doc('remarks'), value: r.notes },
        ]} />
        <DocumentLines lines={r.lines} />
        <DocumentTotals lines={r.lines} totals={r.totals} totalLabel={t('eachTotal')} />
      </div>
      {canUpdate && (
        <div className={styles.actions}>
          {r.status === 'ACTIVE' && <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('PAUSED')}>{t('pause')}</Button>}
          {r.status === 'PAUSED' && <Button variant="secondary" loading={changing.isLoading} onClick={() => void setStatus('ACTIVE')}>{t('resume')}</Button>}
          <LinkButton variant="primary" to={`${recurringPath(r.id)}/edit`} state={{ from: listPath }}>{common('edit')}</LinkButton>
        </div>
      )}
    </Panel>
  )
}
