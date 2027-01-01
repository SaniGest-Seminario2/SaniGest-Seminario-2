import { translator } from '@/shared/i18n'
import { faCalendarDays } from '@fortawesome/free-solid-svg-icons'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { Icon, Panel } from '@/components/ui'
import { DASHBOARD_PERIOD_LABELS, DASHBOARD_PERIODS, dashboardRange, daysBetween, fiscalYearRange, MIN_DATE } from '@/services/dashboard/period'
import type { RangeParams } from '@/hooks/dashboard/useRangeParams'
import styles from './Dashboard.module.css'
import { FISCAL_YEAR } from '@/constants/dashboard'

const t = translator('dashboard')
const common = translator('common')

/**
 * Quick periods and "Desde"/"Hasta" dates of the dashboard and of the financial reports. `fiscalYearStartMonth` adds the current
 * fiscal year if it does not start in January: that one is "Este año".
 */
export function RangeToolbar({ from, to, error, range, period, setRange, fiscalYearStartMonth = 1 }: RangeParams & { fiscalYearStartMonth?: number }) {
  const fiscalYear = fiscalYearRange(fiscalYearStartMonth)
  const days = range ? daysBetween(range.from, range.to) : 0
  return (
    <Panel className={styles.toolbar}>
      <div className={styles.rangeSummary}>
        <span className={styles.rangeIcon}><Icon icon={faCalendarDays} /></span>
        {range
          ? (
            <div>
              <strong>{formatBusinessDate(range.from)} – {formatBusinessDate(range.to)}</strong>
              <small>{t('totalDays', { count: days })}</small>
            </div>
          )
          : <p className={styles.fieldError} role="alert">{error}</p>}
      </div>
      <div className={styles.periods} role="group" aria-label={t('period')}>
        {DASHBOARD_PERIODS.map((part) => (
          <button key={part} type="button" className={styles.period} aria-pressed={period === part}
            onClick={() => setRange(dashboardRange(part, new Date()))}>
            {DASHBOARD_PERIOD_LABELS[part]}
          </button>
        ))}
        {fiscalYearStartMonth !== 1 && (
          <button type="button" className={styles.period} aria-pressed={range?.from === fiscalYear.from && range.to === fiscalYear.to}
            onClick={() => setRange(fiscalYear)}>
            {FISCAL_YEAR}
          </button>
        )}
      </div>
      <div className={styles.dates}>
        <label>{common('from')}
          <input type="date" value={from ?? ''} min={MIN_DATE} max={to} aria-invalid={error !== null || undefined}
            onChange={(event) => setRange({ from: event.target.value || undefined, to })} />
        </label>
        <label>{common('to')}
          <input type="date" value={to ?? ''} min={from ?? MIN_DATE} aria-invalid={error !== null || undefined}
            onChange={(event) => setRange({ from, to: event.target.value || undefined })} />
        </label>
      </div>
    </Panel>
  )
}
