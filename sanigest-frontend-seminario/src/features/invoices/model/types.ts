import type { FiscalReceiptType } from '@/features/customers/model/types'
import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { CashPaymentDetail, CashPaymentInput } from '@/features/shared-ledger/model/cashPayment'
import type { Amounts } from '@/shared/lib/decimal'
import type { ProductType, ProductUnit } from '@/features/products/model/types'

/**
 * Contrato de facturación (billing-service). Ver ../api/contract.md: si cambia algo, se actualizan este
 * archivo y ese documento en el mismo PR.
 */

export type InvoiceStatus = 'DRAFT' | 'ISSUED'
/** Lo mueve Cuentas por cobrar; `null` en los borradores, que no generan cuenta por cobrar. */
export type PaymentStatus = 'PAID' | 'PENDING' | 'PARTIAL'
export type ReceiptType = 'CONSUMIDOR_FINAL' | 'CREDITO_FISCAL' | 'REGIMEN_ESPECIAL' | 'GUBERNAMENTAL'
export type PaymentCondition = 'CASH' | 'CREDIT'
/** Tipo de ingreso que se declara en el 607, en el orden de los códigos de la DGII. */
export const INCOME_TYPES = ['OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER'] as const
export type IncomeType = (typeof INCOME_TYPES)[number]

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
export type CreateInvoiceRequest = CashPaymentInput & {
  customerId: string
  receiptType: ReceiptType
  paymentCondition: PaymentCondition
  /** Fecha de negocio `AAAA-MM-DD`. */
  issueDate: string
  /** Obligatoria con `CREDIT` y ≥ `issueDate`; no se envía con `CASH`. */
  dueDate?: string
  notes?: string
  /** Sin él, `OPERATIONS`. */
  incomeType?: IncomeType
  /** Se suman al total. */
  taxes?: AddedTaxes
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
  /** Unidad de medida al guardar; `null` en las anteriores a guardarla. */
  unit: ProductUnit | null
  quantity: string
  unitPrice: string
  discountPercent: string
  itbisRate: string
  itbisExempt: boolean
}

/** Lo que la DGII exige de la empresa en el documento impreso, además del nombre y el RNC; `email`, si la empresa lo muestra. */
export type IssuerDetails = {
  legalName: string | null; address: string | null; municipality: string | null; province: string | null; email: string | null
}

export type InvoiceDetail = CashPaymentDetail & {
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
  /** Quién la emite, guardado al emitir; `null` en un borrador y en las emitidas antes de guardarlo. */
  issuerName: string | null
  issuerTaxId: string | null
  /** Como `issuerName`; `null` también en las emitidas antes de guardarlos. */
  issuer: IssuerDetails | null
  /** Vencimiento de la secuencia del NCF; `null` si no vence. */
  ncfExpiresOn: string | null
  paymentCondition: PaymentCondition
  issueDate: string
  dueDate: string | null
  notes: string | null
  lines: InvoiceLine[]
  incomeType: IncomeType
  /** Dentro de `totals.total`. */
  taxes: AddedTaxes
  /** Importes que calcula el servidor (regla de redondeo en contract.md). */
  totals: Amounts
  /** Saldo pendiente y estado de cobro: los mueve Cuentas por cobrar. En un borrador, `"0.00"` y `null`. */
  balance: string
  paymentStatus: PaymentStatus | null
  version: number
  createdAt: string
  updatedAt: string
  /** Suma de sus notas de crédito. Lo cobrado es `totals.total − credited − balance`. */
  credited: string
  /** Lo que retuvo el cliente en sus cobros: salda la factura sin que entre dinero. */
  isrWithheld: string
  itbisWithheld: string
  /** Envío a la DGII; `null` si no es electrónica (o es un borrador). */
  electronic: ElectronicInvoice | null
  /** Cotización de la que salió: sus precios se respetan al editar el borrador. */
  quote: { id: string; number: string } | null
  /** Factura recurrente que la creó: sus precios también se respetan. */
  recurringInvoiceId: string | null
}

/**
 * `PENDING`: aún sin enviar o la DGII no responde (se reintenta solo). `IN_PROCESS`: recibida, falta el resultado.
 * `REJECTED`: sin validez fiscal; se corrige y se reenvía con otro e-NCF.
 */
export type ElectronicStatus = 'PENDING' | 'IN_PROCESS' | 'ACCEPTED' | 'ACCEPTED_CONDITIONAL' | 'REJECTED'
export type ElectronicInvoice = {
  status: ElectronicStatus
  /** Motivo del rechazo, observación o por qué sigue pendiente. */
  message: string | null
  securityCode: string | null
  /** Contenido del QR de la factura impresa. */
  qrUrl: string | null
  signedAt: string | null
  /** Emitida con la DGII simulada: sin validez fiscal. */
  simulated: boolean
}

/** La respuesta de la DGII llega en segundo plano: mientras falte, se consulta cada `POLL_MS`. */
export const POLL_MS = 3000
export const isWaiting = (e: ElectronicInvoice) => e.status === 'PENDING' || e.status === 'IN_PROCESS'

/** Fila de `GET /companies/{companyId}/invoices`. */
export type InvoiceSummary = Pick<InvoiceDetail,
  'id' | 'number' | 'customerId' | 'customerName' | 'issueDate' | 'dueDate' | 'paymentCondition' | 'balance' | 'paymentStatus' | 'status' | 'credited'> & {
  total: string
  electronicStatus: ElectronicStatus | null
}

/** Indicadores sobre **todas** las facturas del filtro (no solo la página), sin borradores y netos de notas de crédito. */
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
export const RECEIPT_TYPES = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL', 'REGIMEN_ESPECIAL', 'GUBERNAMENTAL'] as const satisfies readonly ReceiptType[]
export const PAYMENT_CONDITIONS = ['CASH', 'CREDIT'] as const satisfies readonly PaymentCondition[]

export const PAYMENT_STATUS_LABELS: Readonly<Record<PaymentStatus, string>> = { PAID: 'Pagada', PENDING: 'Pendiente', PARTIAL: 'Parcial' }
/** Una factura acreditada entera. */
export const ANNULLED_LABEL = 'Anulada'
export const STATUS_FILTER_LABELS: Readonly<Record<InvoiceStatusFilter, string>> = { DRAFT: 'Borrador', ...PAYMENT_STATUS_LABELS }
export const RECEIPT_TYPE_LABELS: Readonly<Record<ReceiptType, string>> = {
  CONSUMIDOR_FINAL: 'Consumidor final', CREDITO_FISCAL: 'Crédito fiscal', REGIMEN_ESPECIAL: 'Regímenes especiales', GUBERNAMENTAL: 'Gubernamental',
}
/** Título del documento impreso; la DGII exige el tipo de comprobante en palabras. */
export const DOCUMENT_TITLES: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'Factura de Crédito Fiscal', CONSUMIDOR_FINAL: 'Factura de Consumo',
  REGIMEN_ESPECIAL: 'Factura para Regímenes Especiales', GUBERNAMENTAL: 'Factura Gubernamental',
}
export const ELECTRONIC_STATUS_LABELS: Readonly<Record<ElectronicStatus, string>> = {
  PENDING: 'Pendiente de envío', IN_PROCESS: 'En proceso', ACCEPTED: 'Aceptada', ACCEPTED_CONDITIONAL: 'Aceptada con observaciones',
  REJECTED: 'Rechazada',
}
export const PAYMENT_CONDITION_LABELS: Readonly<Record<PaymentCondition, string>> = { CASH: 'Contado', CREDIT: 'Crédito' }
export const INCOME_TYPE_LABELS: Readonly<Record<IncomeType, string>> = {
  OPERATIONS: 'Por operaciones (no financieros)', FINANCIAL: 'Ingresos financieros', EXTRAORDINARY: 'Ingresos extraordinarios',
  RENTAL: 'Ingresos por arrendamientos', ASSET_SALE: 'Venta de activo depreciable', OTHER: 'Otros ingresos',
}
export const INCOME_TYPE_OPTIONS = INCOME_TYPES.map((value) => ({ value, label: INCOME_TYPE_LABELS[value] }))
export const INCOME_TYPE_HINT = 'Va en el 607. Cámbialo si cobras un alquiler, vendes un activo o no es una venta normal del negocio.'
/** Serie del NCF de cada comprobante (Norma General 06-2018 de la DGII). */
export const NCF_SERIES: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'B01', CONSUMIDOR_FINAL: 'B02', REGIMEN_ESPECIAL: 'B14', GUBERNAMENTAL: 'B15',
}
/** El comprobante habitual de la ficha del cliente. */
export const RECEIPT_TYPE_OF_CUSTOMER: Readonly<Record<FiscalReceiptType, ReceiptType>> = {
  FINAL_CONSUMER: 'CONSUMIDOR_FINAL', TAX_CREDIT: 'CREDITO_FISCAL', SPECIAL_REGIME: 'REGIMEN_ESPECIAL', GOVERNMENTAL: 'GUBERNAMENTAL',
}

export type InvoiceUsage = { used: number; max: number | null }
