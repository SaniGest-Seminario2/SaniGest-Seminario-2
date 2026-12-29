import type { PaymentStatus } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import type { Withholding, WithholdingInput } from './withholding'

const doc = translator('documents')

/**
 * Piezas comunes de Cuentas por cobrar y Cuentas por pagar: un documento a crédito con saldo, sus pagos (cobros o
 * pagos a proveedores) y la antigüedad del saldo. Cada módulo define sus filas y su versión del documento.
 */

export type { PaymentStatus }

/** Filtro "Estado": el de pago, o `OVERDUE` (saldo > 0 y vencimiento anterior a hoy, calculado por el servidor). */
export type LedgerStatusFilter = PaymentStatus | 'OVERDUE'
/** Tramos de antigüedad por días de atraso. `CURRENT` = por vencer (vence hoy o después). */
export type AgingBucket = 'CURRENT' | 'D1_30' | 'D31_60' | 'D61_90' | 'D90_PLUS'
export type PaymentMethod = 'CASH' | 'TRANSFER' | 'CARD' | 'CHECK'
export type LedgerSort = 'dueDate' | '-dueDate' | '-balance'

/** Saldos por antigüedad sobre **todo** el filtro (no solo la página). */
export type AgingTotals = {
  outstanding: string
  overdue: string
  current: string
  d1_30: string
  d31_60: string
  d61_90: string
  d90Plus: string
}

/** Un cobro o un pago: inmutable, con número correlativo de la empresa (`REC-000001` o `PAG-000001`). */
export type LedgerPayment = {
  id: string
  number: string
  /** Lo que bajó el saldo, con lo retenido. */
  amount: string
  paymentDate: string
  /** `null` si el cliente entregó solo la constancia de retención: no entró dinero. */
  method: PaymentMethod | null
  reference: string | null
  notes: string | null
  /** Nombre visible de quien lo registró. */
  createdBy: string
  createdAt: string
  isrWithheld: string
  itbisWithheld: string
  /** El dinero que se movió: `amount` menos lo retenido. */
  net: string
  /** Concepto, tasa y base; solo en los pagos a proveedores que retuvieron. */
  withholding: Withholding | null
}

/** Cuerpo del pago sin la versión del documento (cada módulo agrega la suya). */
export type LedgerPaymentFields = {
  amount: string
  paymentDate: string
  /** Sin él ni `account` cuando todo el monto lo retuvo el cliente. */
  method?: PaymentMethod
  /** Id de la cuenta donde entra o de la que sale el dinero. */
  account?: string
  /** `null` si está vacía. */
  reference: string | null
  notes: string | null
  /** Lo que retuvo el cliente, dentro de `amount`. Solo en cobros. */
  isrWithheld?: string
  itbisWithheld?: string
  /** Lo que se le retiene al proveedor. Solo en pagos. */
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
/** Métodos que exigen referencia (número de transferencia o de cheque). */
export const METHODS_WITH_REFERENCE: readonly PaymentMethod[] = ['TRANSFER', 'CHECK']
/** El efectivo no tiene número que anotar: ni se pide ni se envía. Con tarjeta es opcional. */
export const takesReference = (method: PaymentMethod) => method !== 'CASH'
