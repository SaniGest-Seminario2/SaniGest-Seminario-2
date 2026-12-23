import type { PaymentStatus } from '@/features/invoices/model/types'

/**
 * Contrato propuesto de cuentas por cobrar y cobros (../api/contract.md): aún no hay backend. Si cambia algo, se
 * actualizan este archivo, el mock (src/mocks/receivables.ts) y ese documento en el mismo PR.
 */

export type { PaymentStatus }

/** Filtro "Estado": el de pago, o `OVERDUE` (saldo > 0 y vencimiento anterior a hoy, calculado por el servidor). */
export type ReceivableStatusFilter = PaymentStatus | 'OVERDUE'
/** Tramos de antigüedad por días de atraso. `CURRENT` = por vencer (vence hoy o después). */
export type AgingBucket = 'CURRENT' | 'D1_30' | 'D31_60' | 'D61_90' | 'D90_PLUS'
export type PaymentMethod = 'CASH' | 'TRANSFER' | 'CARD' | 'CHECK'
export type ReceivablesSort = 'dueDate' | '-dueDate' | '-balance'

/** Una cuenta por cobrar es una factura emitida a crédito. Dinero: string con 2 decimales. */
export type ReceivableSummary = {
  invoiceId: string
  invoiceNumber: string
  ncf: string
  customerId: string
  customerName: string
  issueDate: string
  dueDate: string
  total: string
  collected: string
  balance: string
  paymentStatus: PaymentStatus
  /** Días desde el vencimiento con saldo > 0; 0 si está al día o pagada. */
  daysOverdue: number
}

/** Indicadores sobre **todo** el filtro (no solo la página). */
export type ReceivablesTotals = {
  outstanding: string
  overdue: string
  current: string
  d1_30: string
  d31_60: string
  d61_90: string
  d90Plus: string
  /** Cobros con `paymentDate` entre `from` y `to` de las cuentas que cumplen la búsqueda y el cliente. */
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
  /** Sobre el vencimiento. */
  from?: string
  to?: string
  /** Sin `status`, las pagadas se excluyen salvo con `includePaid=true`. */
  includePaid?: boolean
  sort?: ReceivablesSort
}

export type Payment = {
  id: string
  /** `REC-000001`: correlativo de la empresa. */
  number: string
  amount: string
  paymentDate: string
  method: PaymentMethod
  reference: string | null
  notes: string | null
  /** Nombre visible de quien lo registró. */
  createdBy: string
  createdAt: string
}

export type ReceivableDetail = ReceivableSummary & {
  /** Versión de la factura: el cobro la envía para detectar cambios entre la lectura y el registro. */
  invoiceVersion: number
  /** Vacío si no tiene `PAYMENTS_READ` (el servidor no los envía). */
  payments: Payment[]
}

export type CreatePaymentRequest = {
  amount: string
  paymentDate: string
  method: PaymentMethod
  /** `null` si está vacía. */
  reference: string | null
  notes: string | null
  invoiceVersion: number
}

export type CreatePaymentResponse = {
  payment: Payment
  balance: string
  paymentStatus: PaymentStatus
  invoiceVersion: number
}

export const STATUS_FILTERS = ['PENDING', 'PARTIAL', 'OVERDUE', 'PAID'] as const satisfies readonly ReceivableStatusFilter[]
export const AGING_BUCKETS = ['CURRENT', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS'] as const satisfies readonly AgingBucket[]
export const PAYMENT_METHODS = ['CASH', 'TRANSFER', 'CARD', 'CHECK'] as const satisfies readonly PaymentMethod[]
export const SORTS = ['dueDate', '-dueDate', '-balance'] as const satisfies readonly ReceivablesSort[]

export const STATUS_FILTER_LABELS: Readonly<Record<ReceivableStatusFilter, string>> = {
  PENDING: 'Pendiente', PARTIAL: 'Parcial', OVERDUE: 'Vencida', PAID: 'Pagada',
}
export const AGING_LABELS: Readonly<Record<AgingBucket, string>> = {
  CURRENT: 'Por vencer', D1_30: '1–30 días', D31_60: '31–60 días', D61_90: '61–90 días', D90_PLUS: '+90 días',
}
export const PAYMENT_METHOD_LABELS: Readonly<Record<PaymentMethod, string>> = {
  CASH: 'Efectivo', TRANSFER: 'Transferencia', CARD: 'Tarjeta', CHECK: 'Cheque',
}
/** Métodos que exigen referencia (número de transferencia o de cheque). */
export const METHODS_WITH_REFERENCE: readonly PaymentMethod[] = ['TRANSFER', 'CHECK']
