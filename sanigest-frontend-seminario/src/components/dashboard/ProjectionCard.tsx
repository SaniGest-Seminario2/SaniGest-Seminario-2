import { locale, translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Button } from '@/components/ui'
import { useGetSalesProjectionQuery } from '@/apis/dashboard/analyticsApi'
import { Card } from './Card'
import { changeOf } from '@/services/dashboard/days'
import styles from './Dashboard.module.css'

const t = translator('dashboard')
const common = translator('common')

const percent = new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 1, signDisplay: 'exceptZero' })
const monthName = new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' })

/** Estimated close of the current month: it does not depend on the chosen period, and if it fails it does not affect the rest of the dashboard. */
export function ProjectionCard({ companyId }: { companyId: number }) {
  const { currentData: p, error, refetch } = useGetSalesProjectionQuery({ companyId }, { skip: !companyId })
  const projected = p ? Number(p.projected) : 0
  const progress = projected > 0 ? Math.min(1, Number(p!.actual) / projected) : 0
  const change = p?.projected ? changeOf(p.projected, p.previousMonth) : null
  return (
    <Card title={t('projection')}
      subtitle={p && t('projectionSubtitle', { month: monthName.format(new Date(`${p.month.from}T00:00:00Z`)) })}>
      {!p && !error && <div className={styles.skeleton} aria-label={t('loadingProjection')} />}
      {!p && error && (
        <p className={styles.empty}>
          {t('projectionFailed')} <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </p>
      )}
      {p && p.projected === null && (
        <p className={styles.empty}>
          {t('notEnough', { amount: formatMoney(p.actual) })}
        </p>
      )}
      {p && p.projected !== null && (
        <div className={styles.projection}>
          <div className={styles.projectionTotal}>
            <small>{t('estimatedClose')}</small>
            <strong>{formatMoney(p.projected)}</strong>
            {change !== null && (
              <span className={styles.changeNone}>{t('versusMonth', { percent: percent.format(change), amount: formatMoney(p.previousMonth) })}</span>
            )}
          </div>
          <div>
            <div className={styles.hbarHead}>
              <span>{t('soldAsOf', { date: formatBusinessDate(p.asOf) })}</span>
              <span className={styles.value}>{formatMoney(p.actual)}</span>
            </div>
            <span className={styles.track}>
              {progress > 0 && <span className={styles.fill} style={{ width: `${progress * 100}%` }} />}
            </span>
          </div>
          <p className={styles.note}>
            {t('projectionNote', { days: p.historyDays })}
          </p>
        </div>
      )}
    </Card>
  )
}
