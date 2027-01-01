import type { AgingBucket, AgingTotals } from '@/types/sharedLedger'

/**
 * Aging of a receivable or payable, with the same rule as the server. `today` is the business date (`YYYY-MM-DD`) in
 * the company's time zone: it is received, never calculated here, so that it is deterministic.
 */

const DAY_MS = 86_400_000
const toUtcTime = (isoDate: string) => {
  const [year, month, day] = isoDate.split('-').map(Number)
  return Date.UTC(year, month - 1, day)
}

/** Days between two business dates (`to` − `from`). */
export const daysBetween = (from: string, to: string) => Math.round((toUtcTime(to) - toUtcTime(from)) / DAY_MS)

/** Days overdue: 0 if it has no balance or if it is due today or later. */
export function daysOverdue(dueDate: string, balance: string, today: string): number {
  if (!hasBalance(balance)) return 0
  return Math.max(0, daysBetween(dueDate, today))
}

/** Overdue: balance > 0 and due date before today (due today → not yet). */
export const isOverdue = (dueDate: string, balance: string, today: string) => daysOverdue(dueDate, balance, today) > 0

/** Aging bucket, or `null` if it no longer has a balance. */
export function agingOf(dueDate: string, balance: string, today: string): AgingBucket | null {
  if (!hasBalance(balance)) return null
  const days = daysOverdue(dueDate, balance, today)
  if (days === 0) return 'CURRENT'
  if (days <= 30) return 'D1_30'
  if (days <= 60) return 'D31_60'
  if (days <= 90) return 'D61_90'
  return 'D90_PLUS'
}

/** Balance > 0 (`"0.00"`, `"0"` and empty do not count). */
export const hasBalance = (balance: string) => /[1-9]/.test(balance)

/** `summary` field of each bucket: the aging filter and its indicators. */
export const AGING_SUMMARY_FIELD = {
  CURRENT: 'current', D1_30: 'd1_30', D31_60: 'd31_60', D61_90: 'd61_90', D90_PLUS: 'd90Plus',
} as const satisfies Record<AgingBucket, keyof AgingTotals>
