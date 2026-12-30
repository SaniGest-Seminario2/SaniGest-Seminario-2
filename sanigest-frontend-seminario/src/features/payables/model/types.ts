import type { PurchaseType } from '@/features/purchases/model/types'
import type { AgingBucket, LedgerPayment, LedgerPaymentFields, LedgerSort, LedgerStatusFilter, PaymentStatus } from '@/features/shared-ledger/model/types'

import type { Schemas } from '@/shared/api'

/**
 * Contract of accounts payable and supplier payments (../api/contract.md, official in docs/payable-api.md). If
 * something changes, this file, the mock (src/mocks/payables.ts) and that document are updated in the same PR.
 */

export type { AgingBucket, PaymentStatus, PurchaseType }
export type PayableStatusFilter = LedgerStatusFilter
export type PayablesSort = LedgerSort

/** A payable is a purchase, an expense or an asset registered on credit, or an imported opening balance. Money: string with 2 decimals. */
export type PayableSummary = Schemas['PayableListItemBody']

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
export type PayablesTotals = Schemas['PayableTotalsBody']

export type PayablesPage = Schemas['PayablePageBody']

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
export type Withholdable = Schemas['WithholdableBody']

export type PayableDetail = Schemas['PayableBody']

export type CreateSupplierPaymentRequest = LedgerPaymentFields & { purchaseVersion: number }

export type CreateSupplierPaymentResponse = Schemas['RegisteredSupplierPaymentBody']
