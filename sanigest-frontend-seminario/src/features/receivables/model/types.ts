import type { PaymentStatus } from '@/features/invoices/model/types'

/**
 * Proposed contract of accounts receivable and collections (../api/contract.md): there is no backend yet. If
 * something changes, this file, the mock (src/mocks/receivables.ts) and that document are updated in the same
 * PR.
 */

import type { AgingBucket, LedgerPayment, LedgerPaymentFields, LedgerStatusFilter, LedgerSort } from '@/features/shared-ledger/model/types'
import type { Schemas } from '@/shared/api'

export type { PaymentStatus }
export type { AgingBucket, PaymentMethod } from '@/features/shared-ledger/model/types'
export {
  AGING_BUCKETS, AGING_LABELS, METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, SORTS, STATUS_FILTER_LABELS, STATUS_FILTERS,
} from '@/features/shared-ledger/model/types'

/** "Estado" filter: the payment one, or `OVERDUE` (balance > 0 and due date before today, calculated by the server). */
export type ReceivableStatusFilter = LedgerStatusFilter
export type ReceivablesSort = LedgerSort
/** A receivable is an invoice issued on credit or an imported opening balance. Money: string with 2 decimals. */
export type ReceivableSummary = Schemas['ReceivableListItemBody']

/** Row of `POST /receivables/opening-balances/import`. The customer's document or name is enough. */
export type OpeningReceivable = {
  customerTaxId: string | null
  customerName: string | null
  number: string
  issueDate: string
  dueDate: string | null
  balance: string
  itbis: string | null
}

/** Indicators over the **whole** filter (not only the page). */
export type ReceivablesTotals = Schemas['ReceivableTotalsBody']

export type ReceivablesPage = Schemas['ReceivablePageBody']

export type ReceivableListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  status?: ReceivableStatusFilter
  aging?: AgingBucket
  customerId?: string
  /** On the due date. */
  from?: string
  to?: string
  /** Without `status`, the paid ones are excluded except with `includePaid=true`. */
  includePaid?: boolean
  sort?: ReceivablesSort
}

/** Collection: `REC-000001`, the company's sequence. */
export type Payment = LedgerPayment

export type ReceivableDetail = Schemas['ReceivableBody']

/** Payment reminder sent: to which email, how many receivables it carries and how much they add up to. */
export type SentReminder = Schemas['SentReminderBody']

/** Days relative to the due date on which a receivable can be reminded; negative, before it is due. */
export const REMINDER_DAYS = [-3, 0, 3, 7, 15, 30] as const
export type ReminderDay = (typeof REMINDER_DAYS)[number]

/** Automatic reminders: without days they are off; `included`, if the plan includes them. */
export type ReminderSchedule = Schemas['ReminderScheduleBody']

/** A customer's balance on credit; `"0.00"` if they owe nothing. */
export type CustomerBalance = Schemas['CustomerBalanceBody']

export type CreatePaymentRequest = LedgerPaymentFields & { invoiceVersion: number }

export type CreatePaymentResponse = Schemas['RegisteredPaymentBody']
