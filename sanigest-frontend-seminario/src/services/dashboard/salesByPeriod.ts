import { addDays } from '@/shared/lib/businessDate'
import { fromCents, toCents } from '@/shared/lib/decimal'
import { daysBetween } from './period'
import type { DailySale } from '@/types/dashboard'

export type ChartGranularity = 'day' | 'week' | 'month'

/** A group of the chart (a day, a week from Monday to Sunday or a month), with the amounts already added up. */
export type SalesBucket = { key: string; from: string; to: string; count: number; total: string; cash: string; credit: string }

/** Up to 45 days it is grouped by day; up to 6 months, by week; more, by month. That way there are never more than ~45 columns. */
export function granularityOf(from: string, to: string): ChartGranularity {
  const span = daysBetween(from, to)
  return span <= 45 ? 'day' : span <= 190 ? 'week' : 'month'
}

const mondayBasedWeekday = (day: string) => (new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7
const startOf = (day: string, granularity: ChartGranularity) =>
  granularity === 'day' ? day : granularity === 'week' ? addDays(day, -mondayBasedWeekday(day)) : `${day.slice(0, 7)}-01`

/**
 * Groups the range's daily sales. The groups without sales are zero (gaps are not hidden) and the ends are trimmed
 * to the range: the first week may start midweek.
 */
export function groupByPeriod(from: string, to: string, days: readonly DailySale[], granularity: ChartGranularity = granularityOf(from, to)): SalesBucket[] {
  const buckets = new Map<string, { from: string; to: string; count: number; total: bigint; cash: bigint; credit: bigint }>()
  for (let day = from, guard = 0; day <= to && guard < 400; day = addDays(day, 1), guard++) {
    const key = startOf(day, granularity)
    const right = buckets.get(key)
    if (right) right.to = day
    else buckets.set(key, { from: day, to: day, count: 0, total: 0n, cash: 0n, credit: 0n })
  }
  for (const day of days) {
    const right = buckets.get(startOf(day.day, granularity))
    if (!right || day.day < from || day.day > to) continue
    right.count += day.count
    right.total += toCents(day.total)
    right.cash += toCents(day.cash)
    right.credit += toCents(day.credit)
  }
  return [...buckets].map(([key, right]) => ({
    key, from: right.from, to: right.to, count: right.count, total: fromCents(right.total), cash: fromCents(right.cash), credit: fromCents(right.credit),
  }))
}

/** "Round" top of the axis (1, 2 or 5 × 10ⁿ) above the maximum. */
export function niceMax(value: number): number {
  if (value <= 0) return 1
  const magnitude = 10 ** Math.floor(Math.log10(value))
  return ([1, 2, 5, 10].find((month) => month * magnitude >= value) ?? 10) * magnitude
}

/** Percentage variation; `null` if there is no base to compare with. */
export function changeOf(current: string, previous: string): number | null {
  const prev = Number(previous)
  if (!(prev > 0)) return null
  return (Number(current) - prev) / prev
}
