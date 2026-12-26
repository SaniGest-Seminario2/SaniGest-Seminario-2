import type { PurchaseType } from '@/features/purchases/model/types'
import type {
  AgingBucket, AgingTotals, LedgerPayment, LedgerPaymentFields, LedgerSort, LedgerStatusFilter, PaymentStatus,
} from '@/features/shared-ledger/model/types'

import type { IsrConcept } from '@/features/shared-ledger/model/withholding'

/**
 * Contrato de cuentas por pagar y pagos a proveedores (../api/contract.md, oficial en docs/payable-api.md). Si cambia
 * algo, se actualizan este archivo, el mock (src/mocks/payables.ts) y ese documento en el mismo PR.
 */

export type { AgingBucket, PaymentStatus, PurchaseType }
export type PayableStatusFilter = LedgerStatusFilter
export type PayablesSort = LedgerSort

/** Una cuenta por pagar es una compra, un gasto o un activo registrado a crédito, o un saldo inicial importado. Dinero: string con 2 decimales. */
export type PayableSummary = {
  purchaseId: string
  /** `CMP-000123`. */
  purchaseNumber: string
  type: PurchaseType
  /** Concepto del gasto, o la primera línea de una compra o un activo. */
  concept: string
  /** Líneas de la compra o el activo (0 en los gastos): el listado muestra "+N" con las demás. */
  lineCount: number
  supplierId: string
  supplierName: string
  supplierInvoiceNumber: string | null
  ncf: string | null
  documentDate: string
  dueDate: string
  total: string
  /** Suma de sus notas de crédito y de débito del proveedor: cambian la deuda, no son pagos. */
  credited: string
  debited: string
  /** `total + debited − credited − balance`. */
  paid: string
  balance: string
  paymentStatus: PaymentStatus
  /** Días desde el vencimiento con saldo > 0; 0 si está al día o pagada. */
  daysOverdue: number
  /** Ya se debía al empezar a usar SaniGest: no tiene compra que abrir y `purchaseNumber` es el que traía. */
  openingBalance: boolean
}

/** Fila de `POST /payables/opening-balances/import`. Basta con el documento o el nombre del proveedor. */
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

/** Indicadores sobre **todo** el filtro (no solo la página). */
export type PayablesTotals = AgingTotals & {
  /** Pagos con `paymentDate` entre `from` y `to` de las cuentas que cumplen la búsqueda, el tipo y el proveedor. */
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
  /** Sobre el vencimiento. */
  from?: string
  to?: string
  /** Sin `status`, las pagadas se excluyen salvo con `includePaid=true`. */
  includePaid?: boolean
  sort?: PayablesSort
}

/** Pago a proveedor: `PAG-000001`, correlativo de la empresa. */
export type SupplierPayment = LedgerPayment

/** Lo que falta por retener: servicios sin ITBIS e ITBIS facturado, con sus notas. */
export type Withholdable = {
  isrBase: string
  itbisBase: string
  /** El que ya usó un pago: los siguientes no pueden usar otro. */
  isrConcept: IsrConcept | null
  /** RNC (9 dígitos, empresa) o cédula (11, persona física). */
  supplierTaxId: string | null
}
/** Retenido en sus pagos; está dentro de `paid`. */
type Withheld = { isrWithheld: string; itbisWithheld: string }

export type PayableDetail = PayableSummary & Withheld & {
  /** Versión de la compra: el pago la envía para detectar cambios entre la lectura y el registro. */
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
