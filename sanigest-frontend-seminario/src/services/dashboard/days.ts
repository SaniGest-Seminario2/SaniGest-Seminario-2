import { addDays } from '@/shared/lib/businessDate'
import { fromCents, toCents } from '@/shared/lib/decimal'
import { daysBetween } from './period'
import type { DailySale } from '@/types/dashboard'

export type Granularity = 'day' | 'week' | 'month'

/** A group of the chart (a day, a week from Monday to Sunday or a month), with the amounts already added up. */
export type Bucket = { key: string; from: string; to: string; count: number; total: string; cash: string; credit: string }

/** Up to 45 days it is grouped by day; up to 6 months, by week; more, by month. That way there are never more than ~45 columns. */
export function granularityOf(from: string, to: string): Granularity {
  const span = daysBetween(from, to)
  return span <= 45 ? 'day' : span <= 190 ? 'week' : 'month'
}

const weekday = (day: string) => (new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7
const startOf = (day: string, g: Granularity) =>
  g === 'day' ? day : g === 'week' ? addDays(day, -weekday(day)) : `${day.slice(0, 7)}-01`

/**
 * Groups the range's daily sales. The groups without sales are zero (gaps are not hidden) and the ends are trimmed
 * to the range: the first week may start midweek.
 */
export function bucketize(from: string, to: string, days: readonly DailySale[], g: Granularity = granularityOf(from, to)): Bucket[] {
  const buckets = new Map<string, { from: string; to: string; count: number; total: bigint; cash: bigint; credit: bigint }>()
  for (let day = from, guard = 0; day <= to && guard < 400; day = addDays(day, 1), guard++) {
    const key = startOf(day, g)
    const b = buckets.get(key)
    if (b) b.to = day
    else buckets.set(key, { from: day, to: day, count: 0, total: 0n, cash: 0n, credit: 0n })
  }
  for (const d of days) {
    const b = buckets.get(startOf(d.day, g))
    if (!b || d.day < from || d.day > to) continue
    b.count += d.count
    b.total += toCents(d.total)
    b.cash += toCents(d.cash)
    b.credit += toCents(d.credit)
  }
  return [...buckets].map(([key, b]) => ({
    key, from: b.from, to: b.to, count: b.count, total: fromCents(b.total), cash: fromCents(b.cash), credit: fromCents(b.credit),
  }))
}

/** "Round" top of the axis (1, 2 or 5 × 10ⁿ) above the maximum. */
export function niceMax(value: number): number {
  if (value <= 0) return 1
  const exp = 10 ** Math.floor(Math.log10(value))
  return ([1, 2, 5, 10].find((m) => m * exp >= value) ?? 10) * exp
}

/** Percentage variation; `null` if there is no base to compare with. */
export function changeOf(current: string, previous: string): number | null {
  const prev = Number(previous)
  if (!(prev > 0)) return null
  return (Number(current) - prev) / prev
}
