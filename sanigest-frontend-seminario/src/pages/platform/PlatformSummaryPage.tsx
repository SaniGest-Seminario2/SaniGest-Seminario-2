import { Link } from 'react-router'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { monthName } from '@/shared/lib/monthName'
import { Alert, Button, DataTable, PageHeader, Panel, Spinner, type Column } from '@/components/ui'
import { useGetPlatformSummaryQuery } from '@/apis/platform/platformApi'
import styles from '@/components/platform/platform.module.css'
import type { PlatformMonth, PlatformSummary } from '@/types/platform'

const t = translator('platform')
const common = translator('common')

/** `2026-12` → "Diciembre 2026". */
const monthLabel = (month: string) => `${monthName(Number(month.slice(5)))} ${month.slice(0, 4)}`

const COLUMNS: readonly Column<PlatformMonth>[] = [
  { key: 'month', header: t('month'), render: (month) => monthLabel(month.month) },
  { key: 'new', header: t('newCompanies'), render: (month) => month.newCompanies },
  { key: 'cancellations', header: t('cancellations'), render: (month) => month.cancellations },
  { key: 'collected', header: t('collected'), align: 'end', render: (month) => formatMoney(month.collected) },
]

export function PlatformSummaryPage() {
  const { data, error, refetch } = useGetPlatformSummaryQuery(undefined, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader title={t('summary')} description={t('summaryText')} />
      {data ? <SummaryView summary={data} /> : error
        ? (
          <Alert variant="error">
            <p>{getErrorMessage(error)}</p>
            <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
          </Alert>
        )
        : <Spinner label={t('loadingSummary')} />}
    </>
  )
}

function SummaryView({ summary: text }: { summary: PlatformSummary }) {
  const current = text.months[text.months.length - 1]
  return (
    <>
      <section className={styles.cards} aria-label={t('companies')}>
        <StatusCard to="ACTIVE" label={t('activeOnes')} value={text.statuses.ACTIVE} />
        <StatusCard to="TRIAL" label={t('inTrial')} value={text.statuses.TRIAL} />
        <StatusCard to="PAST_DUE" label={t('pastDue')} value={text.statuses.PAST_DUE} />
        <StatusCard to="READ_ONLY" label={t('expiredOnes')} value={text.statuses.READ_ONLY} />
        <StatusCard to="CANCELED" label={t('canceledOnes')} value={text.statuses.CANCELED} />
        <StatusCard to="SUSPENDED" label={t('suspendedOnes')} value={text.statuses.SUSPENDED} />
      </section>
      <section className={styles.cards} aria-label={t('incomeAndTrials')}>
        <div>
          <small>{t('expectedMonthly')}</small>
          <strong>{formatMoney(text.expectedMonthly)}</strong>
          <span>{t('expectedText')}</span>
        </div>
        <div>
          <small>{t('collectedThisMonth')}</small>
          <strong>{formatMoney(current.collected)}</strong>
        </div>
        <div>
          <small>{t('convertedTrials')}</small>
          <strong>{text.finishedTrials === 0 ? '—' : `${Math.round((text.convertedTrials * 100) / text.finishedTrials)}%`}</strong>
          <span>{text.finishedTrials === 0 ? t('noneFinished') : t('convertedOf', { converted: text.convertedTrials, finished: text.finishedTrials })}</span>
        </div>
        <Link to="/platform/subscriptions?view=TRIAL_ENDING">
          <small>{t('endingTrials')}</small>
          <strong>{text.endingTrials}</strong>
          <span>{t('next7Days')}</span>
        </Link>
        <Link to="/platform/subscriptions?view=RENEWAL_FAILED">
          <small>{t('failedRenewals')}</small>
          <strong className={text.failedRenewals > 0 ? styles.danger : undefined}>{text.failedRenewals}</strong>
          <span>{t('declinedUnpaid')}</span>
        </Link>
      </section>
      <Panel>
        <h2 className={styles.heading}>{t('lastSixMonths')}</h2>
        <DataTable caption={t('lastSixMonths')} columns={COLUMNS} rows={[...text.months].reverse()} rowKey={(month) => month.month} />
      </Panel>
    </>
  )
}

function StatusCard({ to, label, value }: { to: string; label: string; value: number }) {
  return (
    <Link to={`/platform/companies?status=${to}`}>
      <small>{label}</small>
      <strong>{value}</strong>
    </Link>
  )
}
