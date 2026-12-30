import type { IncomeType, InvoiceLine, InvoiceLineInput } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import type { Amounts } from '@/shared/lib/decimal'

const t = translator('recurring')

/** Recurring invoices contract (the backend's docs/recurring-invoice-api.md). */

/** `FINISHED`: its end date passed. */
export const RECURRING_STATUSES = ['ACTIVE', 'PAUSED', 'FINISHED'] as const
export type RecurringStatus = (typeof RECURRING_STATUSES)[number]
export const RECURRING_STATUS_LABELS: Readonly<Record<RecurringStatus, string>> = {
  ACTIVE: t('status_ACTIVE'), PAUSED: t('status_PAUSED'), FINISHED: t('status_FINISHED'),
}
export const STATUS_NOTES: Readonly<Record<RecurringStatus, string>> = {
  ACTIVE: t('note_ACTIVE'),
  PAUSED: t('note_PAUSED'),
  FINISHED: t('note_FINISHED'),
}

export const FREQUENCIES = ['MONTHLY', 'BIMONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'ANNUAL'] as const
export type Frequency = (typeof FREQUENCIES)[number]
export const FREQUENCY_LABELS: Readonly<Record<Frequency, string>> = {
  MONTHLY: t('frequency_MONTHLY'), BIMONTHLY: t('frequency_BIMONTHLY'), QUARTERLY: t('frequency_QUARTERLY'),
  SEMIANNUAL: t('frequency_SEMIANNUAL'), ANNUAL: t('frequency_ANNUAL'),
}

export type CreateRecurringRequest = {
  customerId: string
  frequency: Frequency
  /** Date of the next invoice, `YYYY-MM-DD`: today or later. It also sets the day of the month. */
  nextDate: string
  /** Last possible date; without it, it does not end. */
  endDate?: string
  /** Days to pay; 0 if it is cash. */
  creditDays: number
  notes?: string
  /** The one of its invoices. Without it, `OPERATIONS`. */
  incomeType?: IncomeType
  lines: InvoiceLineInput[]
}
export type UpdateRecurringRequest = CreateRecurringRequest & { version: number }

export type RecurringDetail = {
  id: string
  companyId: number
  status: RecurringStatus
  customerId: string
  customerName: string
  customerTaxId: string | null
  frequency: Frequency
  /** `null` if it finished. */
  nextDate: string | null
  endDate: string | null
  creditDays: number
  notes: string | null
  incomeType: IncomeType
  lines: InvoiceLine[]
  totals: Amounts
  /** Last draft created. */
  lastInvoice: { id: string; number: string } | null
  version: number
  createdAt: string
  updatedAt: string
}

export type RecurringSummary = Pick<RecurringDetail, 'id' | 'status' | 'customerName' | 'frequency' | 'nextDate'> & { total: string }
export type RecurringPage = { items: RecurringSummary[]; page: number; size: number; totalElements: number; totalPages: number }
export type RecurringListParams = { companyId: number; page?: number; size?: number; search?: string; status?: RecurringStatus }

export const RECURRING_PATH = '/invoices/recurring'
export const recurringPath = (id: string) => `${RECURRING_PATH}/${id}`
