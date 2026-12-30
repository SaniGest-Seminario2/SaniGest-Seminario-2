import { addMonths } from './monthClosing'
import { it1DueDate } from './it1'
import { dueDate } from './taxReport'

/** Returns marked as filed (the backend's docs/tax-filings.md). SaniGest only notes it: it does not submit them. */

export const TAX_FORMS = ['606', '607', '608', 'IT1'] as const
export type TaxForm = (typeof TAX_FORMS)[number]
export const FORM_LABELS: Readonly<Record<TaxForm, string>> = { 606: '606', 607: '607', 608: '608', IT1: 'IT-1' }
export const FORM_PATHS: Readonly<Record<TaxForm, string>> = {
  606: '/reports/606', 607: '/reports/607', 608: '/reports/608', IT1: '/reports/it1',
}

export type TaxFilingEvent = {
  form: TaxForm
  /** `UNDONE`: the mark was removed. */
  action: 'FILED' | 'UNDONE'
  filedOn: string | null
  actorName: string | null
  occurredAt: string
}
export type TaxFilings = {
  companyId: number
  month: string
  /** The current ones, at most one per form. */
  filings: TaxFilingEvent[]
  /** History of the month, the most recent first. */
  events: TaxFilingEvent[]
}

export const formDueDate = (form: TaxForm, month: string) => (form === 'IT1' ? it1DueDate(month) : dueDate(month))
/** First day on which the month can be filed. */
export const firstFilingDay = (month: string) => `${addMonths(month, 1)}-01`

export type FilingState = 'FILED' | 'PENDING' | 'OVERDUE' | 'IN_PROGRESS'
export function filingState(filing: TaxFilingEvent | undefined, form: TaxForm, month: string, today: string): FilingState {
  if (filing) return 'FILED'
  if (today < firstFilingDay(month)) return 'IN_PROGRESS'
  return today > formDueDate(form, month) ? 'OVERDUE' : 'PENDING'
}
