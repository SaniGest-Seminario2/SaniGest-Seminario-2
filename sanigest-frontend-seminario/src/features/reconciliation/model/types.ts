import type { MovementOrigin } from '@/features/movements/model/types'
import type { Page } from '@/shared/api'
import { addDays } from '@/shared/lib/businessDate'

/**
 * Contract of the bank reconciliation (the backend's docs/bank-reconciliation.md). The amounts are signed: positive, it
 * comes into the account. If something changes, this file and the mock (src/mocks/reconciliation.ts) are updated in the
 * same PR.
 */

/** Money in or out seen from the account being reconciled. */
export type AccountMovement = {
  id: string
  number: string
  date: string
  concept: string
  party: string | null
  reference: string | null
  amount: string
  origin: MovementOrigin
}

/** Bank statement line. */
export type StatementLine = {
  id: string
  date: string
  description: string
  reference: string | null
  amount: string
  /** The ones it is reconciled with; empty if it is pending. */
  movements: AccountMovement[]
  /** Single match of a pending one. */
  suggestion: AccountMovement | null
  /** Both, `null` if it is pending. */
  reconciledBy: string | null
  reconciledAt: string | null
}

export type Reconciliation = Page<StatementLine> & {
  /** Of the whole period, without the status filter. */
  summary: {
    lines: number
    pendingLines: number
    suggestedLines: number
    pendingMovements: number
    /** Money in minus money out according to the bank and according to what is recorded. */
    statementNet: string
    movementsNet: string
    difference: string
  }
  /** The plan allows importing and reconciling. */
  included: boolean
}

export const LINE_STATUSES = ['PENDING', 'RECONCILED'] as const
export type LineStatus = (typeof LINE_STATUSES)[number]

export type Period = { from: string; to: string }
export type AccountPeriod = Period & { companyId: number; accountId: string }

/** `occurrence`: 1, 2… among the file's identical lines. */
export type StatementRow = { date: string; description: string; reference: string | null; amount: string; occurrence: number }

const MAX_MONTHS = 3
/** Days that always fit in {@link MAX_MONTHS} months. */
const SAFE_DAYS = 88

/** The same limit as the server. */
export function isTooLong({ from, to }: Period): boolean {
  const [y, m, d] = from.split('-').map(Number)
  const lastDay = new Date(Date.UTC(y, m - 1 + MAX_MONTHS + 1, 0)).getUTCDate()
  return to >= new Date(Date.UTC(y, m - 1 + MAX_MONTHS, Math.min(d, lastDay))).toISOString().slice(0, 10)
}

/** Period that shows those dates; if they do not fit, the most recent ones. */
export function periodOf(dates: readonly string[]): Period | null {
  if (dates.length === 0) return null
  const sorted = [...dates].sort()
  const to = sorted[sorted.length - 1]
  const earliest = addDays(to, -SAFE_DAYS)
  return { from: sorted[0] > earliest ? sorted[0] : earliest, to }
}
