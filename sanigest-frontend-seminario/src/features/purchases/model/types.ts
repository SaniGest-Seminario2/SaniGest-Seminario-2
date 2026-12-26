import type { CashPaymentDetail, CashPaymentInput } from '@/features/shared-ledger/model/cashPayment'
import type { Amounts } from '@/shared/lib/decimal'

import type { WithholdingInput } from '@/features/shared-ledger/model/withholding'
import type { PurchaseTaxes } from './taxes'

/**
 * Contrato **propuesto** de compras y gastos (aún sin backend). Ver ../api/contract.md: si cambia algo, se actualizan
 * este archivo y ese documento en el mismo PR.
 */

export type PurchaseType = 'PURCHASE' | 'EXPENSE' | 'ASSET'
export type PurchaseStatus = 'DRAFT' | 'REGISTERED'
/** Lo mueve Cuentas por pagar; `null` en los borradores, que no generan obligación. */
export type PaymentStatus = 'PAID' | 'PENDING' | 'PARTIAL'
export type ReceiptType = 'CREDITO_FISCAL' | 'CONSUMO' | 'COMPRAS' | 'GASTOS_MENORES' | 'OTRO'
export type PaymentCondition = 'CASH' | 'CREDIT'
export type ReceptionStatus = 'PENDING' | 'COMPLETE' | 'PARTIAL'
export type ExpenseCategory = 'ELECTRICITY' | 'RENT' | 'TELECOM' | 'TRANSPORT' | 'MAINTENANCE' | 'ADVERTISING'
  | 'PROFESSIONAL_SERVICES' | 'OTHER'
/** Tipo de bienes y servicios comprados del formato 606 de la DGII. */
export type CostType = 'PERSONNEL' | 'WORK_SUPPLIES_SERVICES' | 'LEASES' | 'FIXED_ASSETS' | 'REPRESENTATION' | 'OTHER_DEDUCTIONS'
  | 'FINANCIAL' | 'EXTRAORDINARY' | 'COST_OF_SALES' | 'ASSET_ACQUISITION' | 'INSURANCE'
export type AssetCategory = 'IT_EQUIPMENT' | 'FURNITURE' | 'MACHINERY' | 'VEHICLES' | 'OTHER'

/** Filtro de estado del listado: el de pago de los registrados, o los borradores. */
export type PurchaseStatusFilter = PaymentStatus | 'DRAFT'

/** Dinero: string con 2 decimales. Cantidades y porcentajes: string decimal (`"2.5"`, `"10.00"`). */
export type PurchaseLineInput = {
  productId: string
  quantity: string
  unitCost: string
  /** 0–100. Opcional: vacío no se envía. */
  discountPercent?: string
  /** ITBIS en % (`"18.00"`). */
  itbisRate: string
}
export type AssetLineInput = Omit<PurchaseLineInput, 'productId'> & { description: string }
export type ExpenseInput = { category: ExpenseCategory; concept: string; amount: string; itbisRate: string }

type CommonInput = CashPaymentInput & {
  supplierId: string
  /** Fecha de negocio `AAAA-MM-DD`. */
  documentDate: string
  supplierInvoiceNumber?: string
  receiptType: ReceiptType
  /** No se envía con `receiptType: OTRO`. */
  ncf?: string
  paymentCondition: PaymentCondition
  /** Obligatorio con `CREDIT` y ≥ `documentDate`; no se envía con `CASH`. */
  dueDate?: string
  notes?: string
  /** Sin él, el habitual del tipo (`defaultCostType`). */
  costType?: CostType
  /** El botón usado: "Guardar borrador" o "Registrar operación". */
  status: PurchaseStatus
  /** Lo que se retiene al pagar; solo al registrar de contado (a crédito se retiene en cada pago). */
  withholding?: WithholdingInput
  /** Sin él, la factura no trae ninguno y su ITBIS se adelanta completo. */
  taxes?: PurchaseTaxes
}

export type PurchaseVariantInput =
  | { type: 'PURCHASE'; lines: PurchaseLineInput[]; receptionStatus: ReceptionStatus; warehouse?: string }
  | { type: 'ASSET'; lines: AssetLineInput[]; assetCategory: AssetCategory; servicesAmount?: string }
  /** `servicesAmount`: parte del importe sin ITBIS que son servicios. Sin él, todo en un gasto y nada en un activo. */
  | { type: 'EXPENSE'; expense: ExpenseInput; servicesAmount?: string }

export type CreatePurchaseRequest = CommonInput & PurchaseVariantInput
export type UpdatePurchaseRequest = CreatePurchaseRequest & { version: number }

/** Importes que calcula el servidor (regla de redondeo en `@/shared/lib/decimal`). */
export type { Amounts }

export type PurchaseLine = Amounts & {
  /** Compra: el producto y su nombre guardado. Activo: `null` y `description`. */
  productId: string | null
  productName: string | null
  description: string | null
  quantity: string
  unitCost: string
  discountPercent: string
  itbisRate: string
}

export type PurchaseDetail = Amounts & CashPaymentDetail & {
  id: string
  companyId: number
  /** `CMP-000123`. */
  number: string
  type: PurchaseType
  status: PurchaseStatus
  supplierId: string
  /** Nombre guardado al registrar: no cambia si luego se renombra el proveedor. */
  supplierName: string
  documentDate: string
  supplierInvoiceNumber: string | null
  receiptType: ReceiptType
  ncf: string | null
  paymentCondition: PaymentCondition
  dueDate: string | null
  notes: string | null
  /** Vacío en los gastos. */
  lines: PurchaseLine[]
  receptionStatus: ReceptionStatus | null
  warehouse: string | null
  assetCategory: AssetCategory | null
  expense: (ExpenseInput & { itbis: string; total: string }) | null
  costType: CostType
  /** Sin ITBIS; suman el subtotal menos el descuento. */
  goodsAmount: string
  servicesAmount: string
  /** El selectivo, las otras tasas y la propina están dentro de `total`. */
  taxes: PurchaseTaxes
  /** Suma de sus notas de crédito y de débito del proveedor. `total` es siempre el de la factura. */
  credited: string
  debited: string
  /** Retenido al proveedor en sus pagos: está dentro de lo pagado. */
  isrWithheld: string
  itbisWithheld: string
  /** Saldo pendiente y estado de pago: los mueve Cuentas por pagar. En un borrador, `"0.00"` y `null`. */
  balance: string
  paymentStatus: PaymentStatus | null
  version: number
  createdAt: string
  updatedAt: string
}

export type ReceptionLine = { productId: string; productName: string; quantity: string }

/** Una entrega recibida después de registrar la compra. */
export type Reception = {
  id: string
  /** `RCP-000123`. */
  number: string
  receptionDate: string
  notes: string | null
  lines: ReceptionLine[]
  createdBy: string
  createdAt: string
}

/** Un producto de la compra, sumando todas sus líneas. */
export type ReceptionProduct = { productId: string; productName: string; ordered: string; received: string; pending: string }

/** `GET /companies/{companyId}/purchases/{id}/receptions`: solo compras registradas. */
export type PurchaseReceptions = {
  purchaseId: string
  receptionStatus: ReceptionStatus
  purchaseVersion: number
  products: ReceptionProduct[]
  /** Vacío si se registró con recepción completa. */
  receptions: Reception[]
}

export type CreateReceptionRequest = {
  receptionDate: string
  notes: string | null
  lines: { productId: string; quantity: string }[]
  purchaseVersion: number
}
export type CreateReceptionResponse = { reception: Reception; purchase: PurchaseReceptions }

/** Fila de `GET /companies/{companyId}/purchases`. */
export type PurchaseSummary = Pick<PurchaseDetail,
  'id' | 'number' | 'supplierId' | 'supplierName' | 'documentDate' | 'type' | 'total' | 'credited' | 'debited' | 'balance' | 'paymentStatus' | 'status'> & {
  /** Concepto del gasto, o la primera línea de una compra o un activo. */
  concept: string
  /** Líneas de la compra o el activo (0 en los gastos): el listado muestra "+N" con las demás. */
  lineCount: number
}

/** Indicadores sobre **todos** los registros del filtro (no solo la página), sin los borradores y netos de notas de proveedores. */
export type PurchasesTotals = {
  purchases: string
  expenses: string
  assets: string
  outstanding: string
  paid: string
  total: string
}

export type PurchasesPage = {
  items: PurchaseSummary[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  summary: PurchasesTotals
}

export type PurchaseListParams = {
  companyId: number
  page?: number
  size?: number
  search?: string
  type?: PurchaseType
  status?: PurchaseStatusFilter
  from?: string
  to?: string
  sort?: '-documentDate' | 'documentDate'
}

export const PURCHASE_TYPES = ['PURCHASE', 'EXPENSE', 'ASSET'] as const satisfies readonly PurchaseType[]
export const PAYMENT_STATUSES = ['PAID', 'PENDING', 'PARTIAL'] as const satisfies readonly PaymentStatus[]
export const STATUS_FILTERS = [...PAYMENT_STATUSES, 'DRAFT'] as const satisfies readonly PurchaseStatusFilter[]
export const RECEIPT_TYPES = ['CREDITO_FISCAL', 'CONSUMO', 'COMPRAS', 'GASTOS_MENORES', 'OTRO'] as const satisfies readonly ReceiptType[]
export const PAYMENT_CONDITIONS = ['CASH', 'CREDIT'] as const satisfies readonly PaymentCondition[]
/** Las que se eligen al registrar: parcial la ponen las recepciones, con sus cantidades. */
export const REGISTRABLE_RECEPTIONS = ['PENDING', 'COMPLETE'] as const satisfies readonly ReceptionStatus[]
export type RegistrableReception = (typeof REGISTRABLE_RECEPTIONS)[number]
export const EXPENSE_CATEGORIES = ['ELECTRICITY', 'RENT', 'TELECOM', 'TRANSPORT', 'MAINTENANCE', 'ADVERTISING',
  'PROFESSIONAL_SERVICES', 'OTHER'] as const satisfies readonly ExpenseCategory[]
export const ASSET_CATEGORIES = ['IT_EQUIPMENT', 'FURNITURE', 'MACHINERY', 'VEHICLES', 'OTHER'] as const satisfies readonly AssetCategory[]
/** En el orden de sus códigos en el 606. */
export const COST_TYPES = ['PERSONNEL', 'WORK_SUPPLIES_SERVICES', 'LEASES', 'FIXED_ASSETS', 'REPRESENTATION', 'OTHER_DEDUCTIONS',
  'FINANCIAL', 'EXTRAORDINARY', 'COST_OF_SALES', 'ASSET_ACQUISITION', 'INSURANCE'] as const satisfies readonly CostType[]

/** Etiqueta corta (listado, filtro). */
export const PURCHASE_TYPE_LABELS: Readonly<Record<PurchaseType, string>> = { PURCHASE: 'Compra', EXPENSE: 'Gasto', ASSET: 'Activo' }
/** Opción del formulario, como en la maqueta. */
export const PURCHASE_TYPE_OPTION_LABELS: Readonly<Record<PurchaseType, string>> = {
  PURCHASE: 'Compra de mercancía o suministros', EXPENSE: 'Gasto operativo', ASSET: 'Adquisición de activos',
}
export const PAYMENT_STATUS_LABELS: Readonly<Record<PaymentStatus, string>> = { PAID: 'Pagado', PENDING: 'Pendiente', PARTIAL: 'Parcial' }
export const STATUS_FILTER_LABELS: Readonly<Record<PurchaseStatusFilter, string>> = { ...PAYMENT_STATUS_LABELS, DRAFT: 'Borrador' }
export const RECEIPT_TYPE_LABELS: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'Crédito fiscal', CONSUMO: 'Consumo', COMPRAS: 'Compras', GASTOS_MENORES: 'Gastos menores', OTRO: 'Otro / No aplica',
}
export const PAYMENT_CONDITION_LABELS: Readonly<Record<PaymentCondition, string>> = { CASH: 'Contado', CREDIT: 'Crédito' }
export const RECEPTION_STATUS_LABELS: Readonly<Record<ReceptionStatus, string>> = {
  PENDING: 'Pendiente de recepción', COMPLETE: 'Recibida completamente', PARTIAL: 'Recibida parcialmente',
}
export const EXPENSE_CATEGORY_LABELS: Readonly<Record<ExpenseCategory, string>> = {
  ELECTRICITY: 'Electricidad', RENT: 'Alquiler', TELECOM: 'Internet y telefonía', TRANSPORT: 'Transporte',
  MAINTENANCE: 'Mantenimiento', ADVERTISING: 'Publicidad', PROFESSIONAL_SERVICES: 'Servicios profesionales', OTHER: 'Otros',
}
/** Con el código que lleva el 606. */
export const COST_TYPE_LABELS: Readonly<Record<CostType, string>> = {
  PERSONNEL: '01 · Gastos de personal', WORK_SUPPLIES_SERVICES: '02 · Trabajos, suministros y servicios', LEASES: '03 · Arrendamientos',
  FIXED_ASSETS: '04 · Gastos de activos fijos', REPRESENTATION: '05 · Gastos de representación', OTHER_DEDUCTIONS: '06 · Otras deducciones admitidas',
  FINANCIAL: '07 · Gastos financieros', EXTRAORDINARY: '08 · Gastos extraordinarios', COST_OF_SALES: '09 · Compras y gastos del costo de venta',
  ASSET_ACQUISITION: '10 · Adquisiciones de activos', INSURANCE: '11 · Gastos de seguros',
}
export const ASSET_CATEGORY_LABELS: Readonly<Record<AssetCategory, string>> = {
  IT_EQUIPMENT: 'Equipos informáticos', FURNITURE: 'Mobiliario', MACHINERY: 'Maquinaria', VEHICLES: 'Vehículos', OTHER: 'Otros activos',
}
