import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'

const t = translator('sales')

/**
 * Quick period selector. The limits are calendar days in the company's zone (America/Santo_Domingo, `todayIso`),
 * not in the browser's. The week goes from Monday to Sunday; the month and the year, complete.
 */

export const PERIODS = ['today', 'week', 'month', 'lastMonth', 'year'] as const
export type Period = (typeof PERIODS)[number]
export type DateRange = { from: string; to: string }

export const PERIOD_LABELS: Readonly<Record<Period, string>> = {
  today: t('period_today'), week: t('period_week'), month: t('period_month'), lastMonth: t('period_lastMonth'), year: t('period_year'),
}
/** Default period, without `from` or `to` in the URL. */
export const DEFAULT_PERIOD: Period = 'month'

const padTwoDigits = (count: number) => String(count).padStart(2, '0')
const lastDayOf = (year: number, month: number) => new Date(Date.UTC(year, month, 0)).getUTCDate()
const monthRange = (year: number, month: number): DateRange => ({
  from: `${year}-${padTwoDigits(month)}-01`, to: `${year}-${padTwoDigits(month)}-${padTwoDigits(lastDayOf(year, month))}`,
})

export function periodRange(period: Period, now: Date = new Date()): DateRange {
  const today = todayIso(now)
  const [year, month, day] = today.split('-').map(Number)
  switch (period) {
    case 'today':
      return { from: today, to: today }
    case 'week': {
      // 0 = Sunday: it counts as the last day of the week.
      const weekday = new Date(Date.UTC(year, month - 1, day)).getUTCDay()
      const monday = addDays(today, -((weekday + 6) % 7))
      return { from: monday, to: addDays(monday, 6) }
    }
    case 'month':
      return monthRange(year, month)
    case 'lastMonth':
      return month === 1 ? monthRange(year - 1, 12) : monthRange(year, month - 1)
    case 'year':
      return { from: `${year}-01-01`, to: `${year}-12-31` }
  }
}

/** The period that matches the range exactly, or `null` (custom range). */
export function periodOf(range: Partial<DateRange>, now: Date = new Date()): Period | null {
  return PERIODS.find((part) => {
    const dateRange = periodRange(part, now)
    return dateRange.from === range.from && dateRange.to === range.to
  }) ?? null
}
