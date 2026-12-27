import { addMonths } from './monthClosing'
import { it1DueDate } from './it1'
import { dueDate } from './taxReport'

/** Declaraciones marcadas como presentadas (docs/tax-filings.md del backend). SaniGest solo lo anota: no las envía. */

export const TAX_FORMS = ['606', '607', '608', 'IT1'] as const
export type TaxForm = (typeof TAX_FORMS)[number]
export const FORM_LABELS: Readonly<Record<TaxForm, string>> = { 606: '606', 607: '607', 608: '608', IT1: 'IT-1' }
export const FORM_PATHS: Readonly<Record<TaxForm, string>> = {
  606: '/reports/606', 607: '/reports/607', 608: '/reports/608', IT1: '/reports/it1',
}

export type TaxFilingEvent = {
  form: TaxForm
  /** `UNDONE`: se quitó la marca. */
  action: 'FILED' | 'UNDONE'
  filedOn: string | null
  actorName: string | null
  occurredAt: string
}
export type TaxFilings = {
  companyId: number
  month: string
  /** Los vigentes, a lo sumo uno por formato. */
  filings: TaxFilingEvent[]
  /** Historial del mes, los más recientes primero. */
  events: TaxFilingEvent[]
}

export const formDueDate = (form: TaxForm, month: string) => (form === 'IT1' ? it1DueDate(month) : dueDate(month))
/** Primer día en que se puede declarar el mes. */
export const firstFilingDay = (month: string) => `${addMonths(month, 1)}-01`

export type FilingState = 'FILED' | 'PENDING' | 'OVERDUE' | 'IN_PROGRESS'
export function filingState(filing: TaxFilingEvent | undefined, form: TaxForm, month: string, today: string): FilingState {
  if (filing) return 'FILED'
  if (today < firstFilingDay(month)) return 'IN_PROGRESS'
  return today > formDueDate(form, month) ? 'OVERDUE' : 'PENDING'
}
