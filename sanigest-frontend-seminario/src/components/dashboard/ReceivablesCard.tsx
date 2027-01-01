import { Link } from 'react-router'
import { useGetReceivablesQuery } from '@/apis/receivables/receivablesApi'
import { translator } from '@/shared/i18n'
import { addDays, formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Badge } from '@/components/ui'
import { Card, CardError } from './Card'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

const ROWS = 5
const DUE_SOON_DAYS = 7

/** What customers owe: overdue, due this week and the invoices that are due (or were due) first. */
export function ReceivablesCard({ companyId }: { companyId: number }) {
  const today = todayIso()
  const options = { skip: !companyId, refetchOnMountOrArgChange: true }
  const all = useGetReceivablesQuery({ companyId, size: ROWS, sort: 'dueDate' }, options)
  const soon = useGetReceivablesQuery({ companyId, size: 1, from: today, to: addDays(today, DUE_SOON_DAYS - 1) }, options)
  const data = all.currentData
  const dueSoon = soon.currentData
  const failed = (all.error && !data) || (soon.error && !dueSoon)
  const ready = data && dueSoon && !failed
  return (
    <Card title={t('receivables')} subtitle={ready ? t('receivablesTotal', { amount: formatMoney(data.summary.outstanding) }) : undefined}
      actions={ready && data.totalElements > 0 && <Link to="/receivables">{t('viewAll')}</Link>}>
      {failed && <CardError onRetry={() => { void all.refetch(); void soon.refetch() }}>{t('receivablesFailed')}</CardError>}
      {!ready && !failed && <div className={styles.listSkeleton} aria-label={t('loadingReceivables')} />}
      {ready && data.totalElements === 0 && <p className={styles.empty}>{t('noReceivables')}</p>}
      {ready && data.totalElements > 0 && (
        <>
          <dl className={styles.figures}>
            <div>
              <dt>{t('overdue')}</dt>
              <dd className={toCents(data.summary.overdue) > 0n ? styles.overdue : undefined}>{formatMoney(data.summary.overdue)}</dd>
            </div>
            <div><dt>{t('dueSoon', { days: DUE_SOON_DAYS })}</dt><dd>{formatMoney(dueSoon.summary.outstanding)}</dd></div>
          </dl>
          <ul className={styles.rows} aria-label={t('receivablesList')}>
            {data.items.map((receivable) => (
              <li key={receivable.invoiceId}>
                <div>
                  <Link to={`/receivables/${receivable.invoiceId}`}>{receivable.customerName}</Link>
                  <small>{receivable.invoiceNumber} · {t(receivable.daysOverdue > 0 ? 'wasDue' : 'isDue', { date: formatBusinessDate(receivable.dueDate) })}</small>
                </div>
                <div className={styles.rowEnd}>
                  <span className={styles.value}>{formatMoney(receivable.balance)}</span>
                  {receivable.daysOverdue > 0 && <Badge tone="danger">{t('overdueBy', { count: receivable.daysOverdue })}</Badge>}
                </div>
              </li>
            ))}
          </ul>
        </>
      )}
    </Card>
  )
}
