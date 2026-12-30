import type { PaymentCondition, PaymentStatus, ReceiptType } from '@/features/invoices/model/types'
import type { Schemas } from '@/shared/api'

/**
 * Sales contract: the backend's `docs/sale-api.md` (notes in ../api/contract.md). If something changes, this file, the
 * mock (src/mocks/sales.ts) and those notes are updated in the same PR.
 */

export type { PaymentCondition, PaymentStatus, ReceiptType }
export { PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, PAYMENT_STATUS_LABELS, PAYMENT_STATUSES } from '@/features/invoices/model/types'

export const SALES_SORTS = ['-issueDate', 'issueDate', '-total'] as const
export type SalesSort = (typeof SALES_SORTS)[number]

/** A sale is an **issued** invoice (never a draft), collected or not. Money: string with 2 decimals. */
export type Sale = Schemas['SaleBody']

/** Indicators over the **whole** filter (not only the page), net of credit notes. The client does not recalculate them. */
export type SalesSummary = Schemas['SaleTotalsBody']

export type SalesPage = Schemas['SalePageBody']

export type SalesListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  /** On `issueDate`, both included. */
  from?: string
  to?: string
  paymentCondition?: PaymentCondition
  paymentStatus?: PaymentStatus
  customerId?: string
  sort?: SalesSort
}
