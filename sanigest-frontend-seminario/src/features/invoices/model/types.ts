import type { Amounts } from '@/shared/lib/decimal'
import type { ProductType } from '@/features/products/model/types'

/**
 * Contrato de facturación (billing-service). Ver ../api/contract.md: si cambia algo, se actualizan este
 * archivo y ese documento en el mismo PR.
 */

export type InvoiceStatus = 'DRAFT' | 'ISSUED'
/** Lo mueve Cuentas por cobrar; `null` en los borradores, que no generan cuenta por cobrar. */
export type PaymentStatus = 'PAID' | 'PENDING' | 'PARTIAL'
export type ReceiptType = 'CONSUMIDOR_FINAL' | 'CREDITO_FISCAL'
export type PaymentCondition = 'CASH' | 'CREDIT'

/** Filtro de estado del listado: el de pago de las emitidas, o los borradores. */
export type InvoiceStatusFilter = 'DRAFT' | PaymentStatus

/** Dinero: string con 2 decimales. Cantidades y porcentajes: string decimal (`"2.5"`, `"10.00"`). */
export type InvoiceLineInput = {
  /** Producto o servicio ACTIVE del catálogo. */
  productId: string
  quantity: string
  /** Precio de venta sin ITBIS. */
  unitPrice: string
  /** 0–100. Opcional: vacío no se envía. */
  discountPercent?: string
  /** ITBIS en % (`"18.00"`). Exento: `"0.00"` con `itbisExempt: true`. */
  itbisRate: string
  /** Operación exenta (no gravada), distinta de la gravada a tasa 0. Solo se envía si es `true`. */
  itbisExempt?: true
}

/** Cuerpo del `POST`. El NCF nunca lo envía el cliente: lo asigna el servidor al emitir. */
export type CreateInvoiceRequest = {
  customerId: string
  receiptType: ReceiptType
  paymentCondition: PaymentCondition
  /** Fecha de negocio `AAAA-MM-DD`. */
  issueDate: string
  /** Obligatoria con `CREDIT` y ≥ `issueDate`; no se envía con `CASH`. */
  dueDate?: string
  notes?: string
  /** El botón usado: "Guardar borrador" o "Emitir factura". */
  status: InvoiceStatus
  lines: InvoiceLineInput[]
}
export type UpdateInvoiceRequest = CreateInvoiceRequest & { version: number }

export type InvoiceLine = Amounts & {
  productId: string
  /** Nombre y tipo guardados al escribir: no cambian si luego se edita el catálogo. */
  productName: string
  productType: ProductType
  quantity: string
  unitPrice: string
  discountPercent: string
  itbisRate: string
  itbisExempt: boolean
}

export type InvoiceDetail = {
  id: string
  companyId: number
  /** `FAC-000123`: correlativo interno, también en los borradores. */
  number: string
  status: InvoiceStatus
  receiptType: ReceiptType
  /** Comprobante fiscal asignado al emitir (`B0100000001`); `null` en un borrador. */
  ncf: string | null
  customerId: string
  /** Nombre y documento guardados al escribir. */
  customerName: string
  customerTaxId: string | null
  paymentCondition: PaymentCondition
  issueDate: string
  dueDate: string | null
  notes: string | null
  lines: InvoiceLine[]
  /** Importes que calcula el servidor (regla de redondeo en contract.md). */
  totals: Amounts
  /** Saldo pendiente y estado de cobro: los mueve Cuentas por cobrar. En un borrador, `"0.00"` y `null`. */
  balance: string
  paymentStatus: PaymentStatus | null
  version: number
  createdAt: string
  updatedAt: string
}

/** Fila de `GET /companies/{companyId}/invoices`. */
export type InvoiceSummary = Pick<InvoiceDetail,
  'id' | 'number' | 'customerId' | 'customerName' | 'issueDate' | 'dueDate' | 'paymentCondition' | 'balance' | 'paymentStatus' | 'status'> & {
  total: string
}

/** Indicadores sobre **todas** las facturas del filtro (no solo la página), sin borradores ni anuladas. */
export type InvoicesTotals = {
  invoiced: string
  collected: string
  outstanding: string
  count: number
}

export type InvoicesPage = {
  items: InvoiceSummary[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  /** `null` sin `SALES_READ`: son las ventas de toda la empresa. */
  summary: InvoicesTotals | null
}

export type InvoiceListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  status?: InvoiceStatusFilter
  paymentCondition?: PaymentCondition
  from?: string
  to?: string
  sort?: '-issueDate' | 'issueDate'
}

export const PAYMENT_STATUSES = ['PAID', 'PENDING', 'PARTIAL'] as const satisfies readonly PaymentStatus[]
/** En el orden del filtro "Estado". */
export const STATUS_FILTERS = ['DRAFT', ...PAYMENT_STATUSES] as const satisfies readonly InvoiceStatusFilter[]
export const RECEIPT_TYPES = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL'] as const satisfies readonly ReceiptType[]
export const PAYMENT_CONDITIONS = ['CASH', 'CREDIT'] as const satisfies readonly PaymentCondition[]

export const PAYMENT_STATUS_LABELS: Readonly<Record<PaymentStatus, string>> = { PAID: 'Pagada', PENDING: 'Pendiente', PARTIAL: 'Parcial' }
export const STATUS_FILTER_LABELS: Readonly<Record<InvoiceStatusFilter, string>> = { DRAFT: 'Borrador', ...PAYMENT_STATUS_LABELS }
export const RECEIPT_TYPE_LABELS: Readonly<Record<ReceiptType, string>> = { CONSUMIDOR_FINAL: 'Consumidor final', CREDITO_FISCAL: 'Crédito fiscal' }
export const PAYMENT_CONDITION_LABELS: Readonly<Record<PaymentCondition, string>> = { CASH: 'Contado', CREDIT: 'Crédito' }
/** Serie del NCF de cada comprobante (Norma General 06-2018 de la DGII). */
export const NCF_SERIES: Readonly<Record<ReceiptType, string>> = { CREDITO_FISCAL: 'B01', CONSUMIDOR_FINAL: 'B02' }

export type InvoiceUsage = { used: number; max: number | null }
