import { fromCents, toCents } from '@/shared/lib/decimal'
import { todayIso } from '@/shared/lib/businessDate'
import { bucketize } from './days'
import type { Range } from './period'
import type { DailyPurchase, DailySale } from '@/types/dashboard'

export const MONTHS_SHOWN = 6

/** A month's sales against what it cost: goods + expenses. Assets (one-off investments) do not count. */
export type MonthBalance = {
  key: string; from: string; to: string
  sales: string; merchandise: string; expenses: string; costs: string; difference: string
}

/** The last `MONTHS_SHOWN` months, from day 1 of the first one to today. */
export function monthsRange(now: Date = new Date()): Range {
  const to = todayIso(now)
  const [year, month] = to.split('-').map(Number)
  return { from: new Date(Date.UTC(year, month - MONTHS_SHOWN, 1)).toISOString().slice(0, 10), to }
}

/** One item per month, without the initial months without movements (from before the company's data). */
export function monthlyBalance({ from, to }: Range, sales: readonly DailySale[], purchases: readonly DailyPurchase[]): MonthBalance[] {
  const months = bucketize(from, to, sales, 'month').map((b) => {
    const sumOf = (type: DailyPurchase['type']) => purchases
      .filter((p) => p.type === type && p.day >= b.from && p.day <= b.to).reduce((n, p) => n + toCents(p.total), 0n)
    const merchandise = sumOf('PURCHASE')
    const expenses = sumOf('EXPENSE')
    return {
      key: b.key, from: b.from, to: b.to, sales: b.total, merchandise: fromCents(merchandise), expenses: fromCents(expenses),
      costs: fromCents(merchandise + expenses), difference: fromCents(toCents(b.total) - merchandise - expenses),
    }
  })
  const first = months.findIndex((m) => toCents(m.sales) !== 0n || toCents(m.costs) !== 0n)
  return first === -1 ? [] : months.slice(first)
}
