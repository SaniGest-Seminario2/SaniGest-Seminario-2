import type { PaymentCondition, PaymentStatus, ReceiptType } from '@/features/invoices/model/types'

/**
 * Contrato de ventas: `docs/sale-api.md` del backend (notas en ../api/contract.md). Si cambia algo, se actualizan este
 * archivo, el mock (src/mocks/sales.ts) y esas notas en el mismo PR.
 */

export type { PaymentCondition, PaymentStatus, ReceiptType }
export { PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, PAYMENT_STATUS_LABELS, PAYMENT_STATUSES } from '@/features/invoices/model/types'

export const SALES_SORTS = ['-issueDate', 'issueDate', '-total'] as const
export type SalesSort = (typeof SALES_SORTS)[number]

/** Una venta es una factura **emitida** (nunca un borrador), cobrada o no. Dinero: string con 2 decimales. */
export type Sale = {
  invoiceId: string
  number: string
  ncf: string
  receiptType: ReceiptType
  customerId: string
  customerName: string
  issueDate: string
  paymentCondition: PaymentCondition
  total: string
  /** Suma de sus notas de crédito. */
  credited: string
  collected: string
  balance: string
  paymentStatus: PaymentStatus
}

/** Indicadores sobre **todo** el filtro (no solo la página), netos de notas de crédito. El cliente no los recalcula. */
export type SalesSummary = {
  total: string
  cash: string
  credit: string
  count: number
  /** `total / count`, HALF_UP a 2 decimales; `"0.00"` sin ventas. */
  averageTicket: string
  outstanding: string
}

export type SalesPage = {
  items: Sale[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  summary: SalesSummary
}

export type SalesListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  /** Sobre `issueDate`, ambos incluidos. */
  from?: string
  to?: string
  paymentCondition?: PaymentCondition
  paymentStatus?: PaymentStatus
  customerId?: string
  sort?: SalesSort
}
