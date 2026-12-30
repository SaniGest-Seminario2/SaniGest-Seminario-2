import type { PaymentStatus } from '@/features/invoices/model/types'

/**
 * Proposed contract of accounts receivable and collections (../api/contract.md): there is no backend yet. If
 * something changes, this file, the mock (src/mocks/receivables.ts) and that document are updated in the same
 * PR.
 */

import type { AgingBucket, AgingTotals, LedgerPayment, LedgerPaymentFields, LedgerStatusFilter, LedgerSort } from '@/features/shared-ledger/model/types'

export type { PaymentStatus }
export type { AgingBucket, PaymentMethod } from '@/features/shared-ledger/model/types'
export {
  AGING_BUCKETS, AGING_LABELS, METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, SORTS, STATUS_FILTER_LABELS, STATUS_FILTERS,
} from '@/features/shared-ledger/model/types'

/** "Estado" filter: the payment one, or `OVERDUE` (balance > 0 and due date before today, calculated by the server). */
export type ReceivableStatusFilter = LedgerStatusFilter
export type ReceivablesSort = LedgerSort
/** A receivable is an invoice issued on credit or an imported opening balance. Money: string with 2 decimals. */
export type ReceivableSummary = {
  invoiceId: string
  invoiceNumber: string
  /** `''` in an opening balance. */
  ncf: string
  customerId: string
  customerName: string
  issueDate: string
  dueDate: string
  total: string
  /** Sum of the invoice's credit notes. */
  credited: string
  collected: string
  balance: string
  paymentStatus: PaymentStatus
  /** Days since the due date with a balance > 0; 0 if it is up to date or paid. */
  daysOverdue: number
  /** It was already owed when SaniGest started being used: it has no invoice to open and `invoiceNumber` is the one it came with. */
  openingBalance: boolean
}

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
export type ReceivablesTotals = AgingTotals & {
  /** Collections with `paymentDate` between `from` and `to` of the receivables that match the search and the customer. */
  collectedInRange: string
}

export type ReceivablesPage = {
  items: ReceivableSummary[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  summary: ReceivablesTotals
}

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

/** What the customer withheld in their payments; it is inside `collected`. */
type Withheld = { isrWithheld: string; itbisWithheld: string }

export type ReceivableDetail = ReceivableSummary & Withheld & {
  /** The most the customer can still withhold. */
  isrWithholdable: string
  itbisWithholdable: string
  /** Version of the invoice: the collection sends it to detect changes between reading and recording. */
  invoiceVersion: number
  /** Date of the last payment reminder sent by email; `null` if none. */
  lastReminderOn: string | null
  /** Empty without `PAYMENTS_READ` (the server does not send them). */
  payments: Payment[]
}

/** Payment reminder sent: to which email, how many receivables it carries and how much they add up to. */
export type SentReminder = { recipientEmail: string; documents: number; total: string; sentOn: string }

/** Days relative to the due date on which a receivable can be reminded; negative, before it is due. */
export const REMINDER_DAYS = [-3, 0, 3, 7, 15, 30] as const
export type ReminderDay = (typeof REMINDER_DAYS)[number]

/** Automatic reminders: without days they are off; `included`, if the plan includes them. */
export type ReminderSchedule = { days: ReminderDay[]; included: boolean }

/** A customer's balance on credit; `"0.00"` if they owe nothing. */
export type CustomerBalance = { customerId: string; outstandingBalance: string }

export type CreatePaymentRequest = LedgerPaymentFields & { invoiceVersion: number }

export type CreatePaymentResponse = Withheld & {
  payment: Payment
  balance: string
  paymentStatus: PaymentStatus
  invoiceVersion: number
}
