import { translator } from '@/shared/i18n'
import { faCalendarDays } from '@fortawesome/free-solid-svg-icons'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { Icon, Panel } from '@/shared/ui'
import { DASHBOARD_PERIOD_LABELS, DASHBOARD_PERIODS, dashboardRange, daysBetween, fiscalYearRange, MIN_DATE } from './model/period'
import type { RangeParams } from './model/useRangeParams'
import styles from './Dashboard.module.css'
import { FISCAL_YEAR } from './model/texts'

const t = translator('dashboard')
const common = translator('common')

/**
 * Períodos rápidos y fechas "Desde"/"Hasta" del dashboard y de los reportes financieros. `fiscalYearStartMonth` añade el ejercicio
 * fiscal en curso si no empieza en enero: ese es "Este año".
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
        {DASHBOARD_PERIODS.map((p) => (
          <button key={p} type="button" className={styles.period} aria-pressed={period === p}
            onClick={() => setRange(dashboardRange(p, new Date()))}>
            {DASHBOARD_PERIOD_LABELS[p]}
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
            onChange={(e) => setRange({ from: e.target.value || undefined, to })} />
        </label>
        <label>{common('to')}
          <input type="date" value={to ?? ''} min={from ?? MIN_DATE} aria-invalid={error !== null || undefined}
            onChange={(e) => setRange({ from, to: e.target.value || undefined })} />
        </label>
      </div>
    </Panel>
  )
}
