import type { PaymentStatus } from '@/features/invoices/model/types'

/**
 * Contrato propuesto de cuentas por cobrar y cobros (../api/contract.md): aún no hay backend. Si cambia algo, se
 * actualizan este archivo, el mock (src/mocks/receivables.ts) y ese documento en el mismo PR.
 */

import type { AgingBucket, AgingTotals, LedgerPayment, LedgerPaymentFields, LedgerStatusFilter, LedgerSort } from '@/features/shared-ledger/model/types'

export type { PaymentStatus }
export type { AgingBucket, PaymentMethod } from '@/features/shared-ledger/model/types'
export {
  AGING_BUCKETS, AGING_LABELS, METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, SORTS, STATUS_FILTER_LABELS, STATUS_FILTERS,
} from '@/features/shared-ledger/model/types'

/** Filtro "Estado": el de pago, o `OVERDUE` (saldo > 0 y vencimiento anterior a hoy, calculado por el servidor). */
export type ReceivableStatusFilter = LedgerStatusFilter
export type ReceivablesSort = LedgerSort
/** Una cuenta por cobrar es una factura emitida a crédito o un saldo inicial importado. Dinero: string con 2 decimales. */
export type ReceivableSummary = {
  invoiceId: string
  invoiceNumber: string
  /** `''` en un saldo inicial. */
  ncf: string
  customerId: string
  customerName: string
  issueDate: string
  dueDate: string
  total: string
  /** Suma de las notas de crédito de la factura. */
  credited: string
  collected: string
  balance: string
  paymentStatus: PaymentStatus
  /** Días desde el vencimiento con saldo > 0; 0 si está al día o pagada. */
  daysOverdue: number
  /** Ya se debía al empezar a usar SaniGest: no tiene factura que abrir y `invoiceNumber` es el que traía. */
  openingBalance: boolean
}

/** Fila de `POST /receivables/opening-balances/import`. Basta con el documento o el nombre del cliente. */
export type OpeningReceivable = {
  customerTaxId: string | null
  customerName: string | null
  number: string
  issueDate: string
  dueDate: string | null
  balance: string
  itbis: string | null
}

/** Indicadores sobre **todo** el filtro (no solo la página). */
export type ReceivablesTotals = AgingTotals & {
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

/** Cobro: `REC-000001`, correlativo de la empresa. */
export type Payment = LedgerPayment

/** Lo que retuvo el cliente en sus cobros; está dentro de `collected`. */
type Withheld = { isrWithheld: string; itbisWithheld: string }

export type ReceivableDetail = ReceivableSummary & Withheld & {
  /** Lo más que el cliente puede retener todavía. */
  isrWithholdable: string
  itbisWithholdable: string
  /** Versión de la factura: el cobro la envía para detectar cambios entre la lectura y el registro. */
  invoiceVersion: number
  /** Fecha del último recordatorio de cobro enviado por correo; `null` si ninguno. */
  lastReminderOn: string | null
  /** Vacío si no tiene `PAYMENTS_READ` (el servidor no los envía). */
  payments: Payment[]
}

/** Recordatorio de cobro enviado: a qué correo, cuántas cuentas lleva y cuánto suman. */
export type SentReminder = { recipientEmail: string; documents: number; total: string; sentOn: string }

/** Días respecto del vencimiento en que se puede recordar una cuenta; negativos, antes de vencer. */
export const REMINDER_DAYS = [-3, 0, 3, 7, 15, 30] as const
export type ReminderDay = (typeof REMINDER_DAYS)[number]

/** Recordatorios automáticos: sin días están desactivados; `included`, si el plan los incluye. */
export type ReminderSchedule = { days: ReminderDay[]; included: boolean }

/** Saldo a crédito de un cliente; `"0.00"` si no debe nada. */
export type CustomerBalance = { customerId: string; outstandingBalance: string }

export type CreatePaymentRequest = LedgerPaymentFields & { invoiceVersion: number }

export type CreatePaymentResponse = Withheld & {
  payment: Payment
  balance: string
  paymentStatus: PaymentStatus
  invoiceVersion: number
}
