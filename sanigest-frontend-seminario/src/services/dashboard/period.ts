import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'

const t = translator('dashboard')

/** Quick periods of the dashboard, in the company's calendar days (`todayIso`). */
export const DASHBOARD_PERIODS = ['last7', 'last30', 'month', 'lastMonth', 'year'] as const
export type DashboardPeriod = (typeof DASHBOARD_PERIODS)[number]
export type DateRange = { from: string; to: string }

export const DASHBOARD_PERIOD_LABELS: Readonly<Record<DashboardPeriod, string>> = {
  last7: t('period_last7'), last30: t('period_last30'), month: t('period_month'), lastMonth: t('period_lastMonth'),
  year: t('period_year'),
}
export const DEFAULT_DASHBOARD_PERIOD: DashboardPeriod = 'last30'
/** The same maximum as analytics-service. */
export const MAX_RANGE_DAYS = 366
export const MIN_DATE = '2000-01-01'

const padTwoDigits = (count: number) => String(count).padStart(2, '0')
const lastDayOf = (year: number, month: number) => new Date(Date.UTC(year, month, 0)).getUTCDate()

export function dashboardRange(period: DashboardPeriod, now: Date = new Date()): DateRange {
  const today = todayIso(now)
  const [year, month] = today.split('-').map(Number)
  switch (period) {
    case 'last7':
      return { from: addDays(today, -6), to: today }
    case 'last30':
      return { from: addDays(today, -29), to: today }
    case 'month':
      return { from: `${year}-${padTwoDigits(month)}-01`, to: today }
    case 'lastMonth': {
      const [fullYear, monthNumber] = month === 1 ? [year - 1, 12] : [year, month - 1]
      return { from: `${fullYear}-${padTwoDigits(monthNumber)}-01`, to: `${fullYear}-${padTwoDigits(monthNumber)}-${padTwoDigits(lastDayOf(fullYear, monthNumber))}` }
    }
    case 'year':
      return { from: `${year}-01-01`, to: today }
  }
}

/** From the start of the current fiscal year to today. */
export function fiscalYearRange(startMonth: number, now: Date = new Date()): DateRange {
  const today = todayIso(now)
  const [year, month] = today.split('-').map(Number)
  return { from: `${month >= startMonth ? year : year - 1}-${padTwoDigits(startMonth)}-01`, to: today }
}

export function dashboardPeriodOf(range: DateRange, now: Date = new Date()): DashboardPeriod | null {
  return DASHBOARD_PERIODS.find((part) => {
    const row = dashboardRange(part, now)
    return row.from === range.from && row.to === range.to
  }) ?? null
}

/** Days between two ISO dates, both included. */
export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000) + 1
}

/** Same length, right before: what the indicators are compared with. */
export function previousRange({ from, to }: DateRange): DateRange {
  const span = daysBetween(from, to)
  return { from: addDays(from, -span), to: addDays(from, -1) }
}

/** Validation message of the range, or `null` if it is valid. */
export function rangeError(from: string | undefined, to: string | undefined): string | null {
  if (!from || !to) return t('rangeMissing')
  if (from < MIN_DATE || to < MIN_DATE) return t('rangeTooOld')
  if (from > to) return t('rangeOrder')
  if (daysBetween(from, to) > MAX_RANGE_DAYS) return t('rangeTooLong', { max: MAX_RANGE_DAYS })
  return null
}
