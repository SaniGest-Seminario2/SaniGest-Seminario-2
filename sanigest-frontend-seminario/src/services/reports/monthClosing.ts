import type { Schemas } from '@/types/api'
import { z } from 'zod'
import { locale, translator } from '@/shared/i18n'

const t = translator('reports')

export type MonthClosingEvent = Schemas['MonthClosingBody.Event']

export type MonthClosing = Schemas['MonthClosingBody']

export const REASON_MAX = 300
/** How many months are offered when closing for the first time or when reopening. */
const OFFERED = 24

const monthName = new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' })

/** `"2026-11"` → `"noviembre de 2026"`. */
export const monthLabel = (month: string): string => monthName.format(new Date(`${month}-01T00:00:00Z`))

export function addMonths(month: string, count: number): string {
  const [year, number] = month.split('-').map(Number)
  return new Date(Date.UTC(year, number - 1 + count, 1)).toISOString().slice(0, 7)
}

/** Last day of the month, YYYY-MM-DD. */
export function endOfMonth(month: string): string {
  const [year, number] = month.split('-').map(Number)
  return new Date(Date.UTC(year, number, 0)).toISOString().slice(0, 10)
}

const monthsBack = (from: string, count: number) => Array.from({ length: count }, (_, index) => addMonths(from, -index))

/** Finished months that are still open, from most recent to oldest. */
export function closableMonths({ closedThrough, lastClosableMonth }: MonthClosing): string[] {
  const closed = closedThrough?.slice(0, 7) ?? ''
  return monthsBack(lastClosableMonth, OFFERED).filter((month) => month > closed)
}

/** Closed months, from most recent to oldest. */
export const reopenableMonths = ({ closedThrough }: MonthClosing): string[] =>
  closedThrough === null ? [] : monthsBack(closedThrough.slice(0, 7), OFFERED)

export const reopenSchema = z.object({
  month: z.string(),
  reason: z.string().trim().min(5, t('reasonMin')).max(REASON_MAX, t('reasonMax', { max: REASON_MAX })),
})
