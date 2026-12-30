import type { PurchaseType } from '@/features/purchases/model/types'
import type {
  AgingBucket, AgingTotals, LedgerPayment, LedgerPaymentFields, LedgerSort, LedgerStatusFilter, PaymentStatus,
} from '@/features/shared-ledger/model/types'

import type { IsrConcept } from '@/features/shared-ledger/model/withholding'

/**
 * Contract of accounts payable and supplier payments (../api/contract.md, official in docs/payable-api.md). If
 * something changes, this file, the mock (src/mocks/payables.ts) and that document are updated in the same PR.
 */

export type { AgingBucket, PaymentStatus, PurchaseType }
export type PayableStatusFilter = LedgerStatusFilter
export type PayablesSort = LedgerSort

/** A payable is a purchase, an expense or an asset registered on credit, or an imported opening balance. Money: string with 2 decimals. */
export type PayableSummary = {
  purchaseId: string
  /** `CMP-000123`. */
  purchaseNumber: string
  type: PurchaseType
  /** The expense's concept, or the first line of a purchase or an asset. */
  concept: string
  /** Lines of the purchase or the asset (0 in expenses): the list shows "+N" with the others. */
  lineCount: number
  supplierId: string
  supplierName: string
  supplierInvoiceNumber: string | null
  ncf: string | null
  documentDate: string
  dueDate: string
  total: string
  /** Sum of the supplier's credit and debit notes: they change the debt, they are not payments. */
  credited: string
  debited: string
  /** `total + debited − credited − balance`. */
  paid: string
  balance: string
  paymentStatus: PaymentStatus
  /** Days since the due date with a balance > 0; 0 if it is up to date or paid. */
  daysOverdue: number
  /** It was already owed when SaniGest started being used: it has no purchase to open and `purchaseNumber` is the one it came with. */
  openingBalance: boolean
}

/** Row of `POST /payables/opening-balances/import`. The supplier's document or name is enough. */
export type OpeningPayable = {
  supplierTaxId: string | null
  supplierName: string | null
  type: PurchaseType
  number: string
  documentDate: string
  dueDate: string | null
  balance: string
  itbis: string | null
}

/** Indicators over the **whole** filter (not only the page). */
export type PayablesTotals = AgingTotals & {
  /** Payments with `paymentDate` between `from` and `to` of the payables that match the search, the type and the supplier. */
  paidInRange: string
}

export type PayablesPage = {
  items: PayableSummary[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  summary: PayablesTotals
}

export type PayableListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  status?: PayableStatusFilter
  aging?: AgingBucket
  type?: PurchaseType
  supplierId?: string
  /** On the due date. */
  from?: string
  to?: string
  /** Without `status`, the paid ones are excluded except with `includePaid=true`. */
  includePaid?: boolean
  sort?: PayablesSort
}

/** Supplier payment: `PAG-000001`, the company's sequence. */
export type SupplierPayment = LedgerPayment

/** What is left to withhold: services without ITBIS and ITBIS invoiced, with their notes. */
export type Withholdable = {
  isrBase: string
  itbisBase: string
  /** The one a payment already used: later ones cannot use another. */
  isrConcept: IsrConcept | null
  /** RNC (9 digits, company) or national ID (11, natural person). */
  supplierTaxId: string | null
}
/** Withheld in its payments; it is inside `paid`. */
type Withheld = { isrWithheld: string; itbisWithheld: string }

export type PayableDetail = PayableSummary & Withheld & {
  /** Version of the purchase: the payment sends it to detect changes between reading and recording. */
  purchaseVersion: number
  payments: SupplierPayment[]
  withholdable: Withholdable
}

export type CreateSupplierPaymentRequest = LedgerPaymentFields & { purchaseVersion: number }

export type CreateSupplierPaymentResponse = Withheld & {
  payment: SupplierPayment
  balance: string
  paymentStatus: PaymentStatus
  purchaseVersion: number
  withholdable: Withholdable
}
