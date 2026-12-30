import type { PaymentStatus } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import type { Withholding, WithholdingInput } from './withholding'

const doc = translator('documents')

/**
 * Common pieces of Cuentas por cobrar and Cuentas por pagar: a document on credit with a balance, its payments
 * (collections or supplier payments) and the aging of the balance. Each module defines its rows and its version
 * of the document.
 */

export type { PaymentStatus }

/** "Estado" filter: the payment one, or `OVERDUE` (balance > 0 and due date before today, calculated by the server). */
export type LedgerStatusFilter = PaymentStatus | 'OVERDUE'
/** Aging buckets by days overdue. `CURRENT` = not due yet (due today or later). */
export type AgingBucket = 'CURRENT' | 'D1_30' | 'D31_60' | 'D61_90' | 'D90_PLUS'
export type PaymentMethod = 'CASH' | 'TRANSFER' | 'CARD' | 'CHECK'
export type LedgerSort = 'dueDate' | '-dueDate' | '-balance'

/** Balances by age over the **whole** filter (not only the page). */
export type AgingTotals = {
  outstanding: string
  overdue: string
  current: string
  d1_30: string
  d31_60: string
  d61_90: string
  d90Plus: string
}

/** A collection or a payment: immutable, with the company's sequence number (`REC-000001` or `PAG-000001`). */
export type LedgerPayment = {
  id: string
  number: string
  /** What the balance went down by, including what was withheld. */
  amount: string
  paymentDate: string
  /** `null` if the customer handed over only the withholding certificate: no money came in. */
  method: PaymentMethod | null
  reference: string | null
  notes: string | null
  /** Visible name of whoever recorded it. */
  createdBy: string
  createdAt: string
  isrWithheld: string
  itbisWithheld: string
  /** The money that moved: `amount` minus what was withheld. */
  net: string
  /** Concept, rate and base; only in the supplier payments that withheld. */
  withholding: Withholding | null
}

/** Body of the payment without the document's version (each module adds its own). */
export type LedgerPaymentFields = {
  amount: string
  paymentDate: string
  /** Without it or `account` when the customer withheld the whole amount. */
  method?: PaymentMethod
  /** Id of the account where the money comes in or it goes out of. */
  account?: string
  /** `null` if it is empty. */
  reference: string | null
  notes: string | null
  /** What the customer withheld, inside `amount`. Only in collections. */
  isrWithheld?: string
  itbisWithheld?: string
  /** What is withheld from the supplier. Only in payments. */
  withholding?: WithholdingInput
}

export const STATUS_FILTERS = ['PENDING', 'PARTIAL', 'OVERDUE', 'PAID'] as const satisfies readonly LedgerStatusFilter[]
export const AGING_BUCKETS = ['CURRENT', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS'] as const satisfies readonly AgingBucket[]
export const PAYMENT_METHODS = ['CASH', 'TRANSFER', 'CARD', 'CHECK'] as const satisfies readonly PaymentMethod[]
export const SORTS = ['dueDate', '-dueDate', '-balance'] as const satisfies readonly LedgerSort[]

export const STATUS_FILTER_LABELS: Readonly<Record<LedgerStatusFilter, string>> = {
  PENDING: doc('paymentStatus_PENDING'), PARTIAL: doc('paymentStatus_PARTIAL'), OVERDUE: doc('paymentStatus_OVERDUE'), PAID: doc('paymentStatus_PAID'),
}
export const AGING_LABELS: Readonly<Record<AgingBucket, string>> = {
  CURRENT: doc('aging_CURRENT'), D1_30: doc('aging_D1_30'), D31_60: doc('aging_D31_60'), D61_90: doc('aging_D61_90'), D90_PLUS: doc('aging_D90_PLUS'),
}
export const PAYMENT_METHOD_LABELS: Readonly<Record<PaymentMethod, string>> = {
  CASH: doc('method_CASH'), TRANSFER: doc('method_TRANSFER'), CARD: doc('method_CARD'), CHECK: doc('method_CHECK'),
}
/** Methods that require a reference (transfer or check number). */
export const METHODS_WITH_REFERENCE: readonly PaymentMethod[] = ['TRANSFER', 'CHECK']
/** Cash has no number to note: it is neither asked for nor sent. With a card it is optional. */
export const takesReference = (method: PaymentMethod) => method !== 'CASH'
