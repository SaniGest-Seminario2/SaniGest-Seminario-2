import { useState } from 'react'
import { Link, useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { DocumentLines, DocumentTotals } from '@/features/invoices/DocumentParts'
import styles from '@/features/invoices/InvoiceDetailPage.module.css'
import { INCOME_TYPE_LABELS } from '@/features/invoices/model/types'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { getErrorMessage } from '@/shared/api'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { Alert, BackLink, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useChangeRecurringInvoiceStatusMutation, useGetRecurringInvoiceQuery } from './api/recurringInvoicesApi'
import { CHANGED, RECURRING_NOT_FOUND, RECURRING_TITLE } from './model/texts'
import { FREQUENCY_LABELS, RECURRING_PATH, recurringPath, STATUS_NOTES, type RecurringDetail } from './model/types'
import { RecurringStatusBadge } from './RecurringStatusBadge'

const t = translator('recurring')
const common = translator('common')
const doc = translator('documents')

export function RecurringDetailRoute() {
  const { recurringId = '' } = useParams()
  return <InvoicesGuard need="read"><RecurringDetailPage key={recurringId} id={recurringId} /></InvoicesGuard>
}

function RecurringDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
