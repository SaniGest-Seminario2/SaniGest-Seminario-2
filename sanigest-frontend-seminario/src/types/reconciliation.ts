import type { Schemas } from './api'
import { addDays } from '@/shared/lib/businessDate'

/**
 * Contract of the bank reconciliation (the backend's docs/bank-reconciliation.md). The amounts are signed: positive, it
 * comes into the account. If something changes, this file and the mock (src/mocks/reconciliation.ts) are updated in the
 * same PR.
 */

/** Money in or out seen from the account being reconciled. */
export type AccountMovement = Schemas['ReconciliationBody.Movement']

/** Bank statement line. */
export type StatementLine = Schemas['ReconciliationBody.Line']

export type Reconciliation = Schemas['ReconciliationBody']

export const LINE_STATUSES = ['PENDING', 'RECONCILED'] as const
export type LineStatus = (typeof LINE_STATUSES)[number]

export type ReconciliationPeriod = { from: string; to: string }
export type AccountPeriod = ReconciliationPeriod & { companyId: number; accountId: string }

/** `occurrence`: 1, 2… among the file's identical lines. */
export type StatementRow = { date: string; description: string; reference: string | null; amount: string; occurrence: number }

const MAX_MONTHS = 3
/** Days that always fit in {@link MAX_MONTHS} months. */
const SAFE_DAYS = 88

/** The same limit as the server. */
export function isTooLong({ from, to }: ReconciliationPeriod): boolean {
  const [year, month, day] = from.split('-').map(Number)
  const lastDay = new Date(Date.UTC(year, month - 1 + MAX_MONTHS + 1, 0)).getUTCDate()
  return to >= new Date(Date.UTC(year, month - 1 + MAX_MONTHS, Math.min(day, lastDay))).toISOString().slice(0, 10)
}

/** Period that shows those dates; if they do not fit, the most recent ones. */
export function periodOf(dates: readonly string[]): ReconciliationPeriod | null {
  if (dates.length === 0) return null
  const sorted = [...dates].sort()
  const to = sorted[sorted.length - 1]
  const earliest = addDays(to, -SAFE_DAYS)
  return { from: sorted[0] > earliest ? sorted[0] : earliest, to }
}
