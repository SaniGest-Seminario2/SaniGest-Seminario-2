import { z } from 'zod'
import { locale, translator } from '@/shared/i18n'

const t = translator('reports')

export type MonthClosingEvent = {
  action: 'CLOSED' | 'REOPENED'
  /** AAAA-MM */
  month: string
  /** Solo en una reapertura. */
  reason: string | null
  actorName: string | null
  occurredAt: string
}

export type MonthClosing = {
  companyId: number
  /** Último día cerrado (AAAA-MM-DD); `null` si nada está cerrado. */
  closedThrough: string | null
  /** El último mes terminado (AAAA-MM). */
  lastClosableMonth: string
  /** Los más recientes primero. */
  events: MonthClosingEvent[]
}

export const REASON_MAX = 300
/** Cuántos meses se ofrecen al cerrar por primera vez o al reabrir. */
const OFFERED = 24

const monthName = new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric', timeZone: 'UTC' })

/** `"2026-11"` → `"noviembre de 2026"`. */
export const monthLabel = (month: string): string => monthName.format(new Date(`${month}-01T00:00:00Z`))

export function addMonths(month: string, count: number): string {
  const [year, number] = month.split('-').map(Number)
  return new Date(Date.UTC(year, number - 1 + count, 1)).toISOString().slice(0, 7)
}

/** Último día del mes, AAAA-MM-DD. */
export function endOfMonth(month: string): string {
  const [year, number] = month.split('-').map(Number)
  return new Date(Date.UTC(year, number, 0)).toISOString().slice(0, 10)
}

const monthsBack = (from: string, count: number) => Array.from({ length: count }, (_, i) => addMonths(from, -i))

/** Meses terminados que siguen abiertos, del más reciente al más antiguo. */
export function closableMonths({ closedThrough, lastClosableMonth }: MonthClosing): string[] {
  const closed = closedThrough?.slice(0, 7) ?? ''
  return monthsBack(lastClosableMonth, OFFERED).filter((m) => m > closed)
}

/** Meses cerrados, del más reciente al más antiguo. */
export const reopenableMonths = ({ closedThrough }: MonthClosing): string[] =>
  closedThrough === null ? [] : monthsBack(closedThrough.slice(0, 7), OFFERED)

export const reopenSchema = z.object({
  month: z.string(),
  reason: z.string().trim().min(5, t('reasonMin')).max(REASON_MAX, t('reasonMax', { max: REASON_MAX })),
})
