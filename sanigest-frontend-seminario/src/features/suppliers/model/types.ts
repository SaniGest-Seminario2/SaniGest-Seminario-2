import { translator } from '@/shared/i18n'

const t = translator('suppliers')
const common = translator('common')
const doc = translator('documents')

/** Contrato en docs/api/suppliers.md: si el backend cambia algo, actualizar ambos en el mismo PR. */

export type SupplyType = 'PRODUCTS' | 'SERVICES' | 'BOTH'
export type SupplierCategory = 'MATERIALS_AND_SUPPLIES' | 'TECHNOLOGY_EQUIPMENT' | 'MERCHANDISE'
  | 'FOOD_AND_BEVERAGES' | 'MAINTENANCE' | 'PROFESSIONAL_SERVICES' | 'OTHER'
export type SupplierPaymentTerm = 'CASH' | 'CREDIT' | 'BOTH'
export type CreditTermDays = 15 | 30 | 60 | 90
export type SupplierStatus = 'ACTIVE' | 'INACTIVE'

/** Solo las propiedades con valor: los valores por defecto los pone el servidor. */
export type CreateSupplierRequest = {
  name: string
  taxId?: string
  contactName?: string
  phone?: string
  email?: string
  address?: string
  supplyType?: SupplyType
  category?: SupplierCategory
  paymentTerm?: SupplierPaymentTerm
  creditTermDays?: CreditTermDays
  status?: SupplierStatus
  notes?: string
}

export type SupplierBody = CreateSupplierRequest & {
  id: string
  companyId: number
  createdBy: string
  createdAt: string | null
  updatedAt: string | null
}

/** Cuerpo del `PUT`: reemplaza todos los campos editables; un opcional que no se envía queda vacío. */
export type UpdateSupplierRequest = CreateSupplierRequest & { version: number }

/** Detalle (`GET` y `PUT` por id). */
export type SupplierDetail = SupplierBody & {
  /** Bloqueo optimista: se devuelve tal cual en el `PUT`. */
  version: number
  /** Lo que se le debe en compras y gastos a crédito (2 decimales); `null` sin permiso para ver Cuentas por pagar. */
  outstandingBalance: string | null
}

/** Fila de `GET /companies/{companyId}/suppliers`. */
export type SupplierListItem = {
  id: string
  name: string
  taxId: string | null
  contactName: string | null
  phone: string | null
  category: SupplierCategory | null
  paymentTerm: SupplierPaymentTerm
  status: SupplierStatus
  /** Lo que se le debe (2 decimales); `null` sin permiso para ver Cuentas por pagar. */
  outstandingBalance: string | null
}

export type SupplierSort = 'name,asc' | 'createdAt,desc'

export type SupplierListParams = {
  companyId: number
  page?: number
  size?: number
  q?: string
  status?: SupplierStatus
  sort?: SupplierSort
}

export const SUPPLY_TYPES = ['BOTH', 'PRODUCTS', 'SERVICES'] as const satisfies readonly SupplyType[]
export const SUPPLIER_CATEGORIES = [
  'MATERIALS_AND_SUPPLIES', 'TECHNOLOGY_EQUIPMENT', 'MERCHANDISE', 'FOOD_AND_BEVERAGES', 'MAINTENANCE',
  'PROFESSIONAL_SERVICES', 'OTHER',
] as const satisfies readonly SupplierCategory[]
export const SUPPLIER_PAYMENT_TERMS = ['CASH', 'CREDIT', 'BOTH'] as const satisfies readonly SupplierPaymentTerm[]
export const CREDIT_TERM_DAYS = [15, 30, 60, 90] as const satisfies readonly CreditTermDays[]
export const SUPPLIER_STATUSES = ['ACTIVE', 'INACTIVE'] as const satisfies readonly SupplierStatus[]

export const SUPPLY_TYPE_LABELS: Readonly<Record<SupplyType, string>> = {
  BOTH: t('supply_BOTH'),
  PRODUCTS: t('supply_PRODUCTS'),
  SERVICES: t('supply_SERVICES'),
}
/** Lista fija por ahora: la administración de categorías queda para después. */
export const SUPPLIER_CATEGORY_LABELS: Readonly<Record<SupplierCategory, string>> = {
  MATERIALS_AND_SUPPLIES: t('category_MATERIALS_AND_SUPPLIES'),
  TECHNOLOGY_EQUIPMENT: t('category_TECHNOLOGY_EQUIPMENT'),
  MERCHANDISE: t('category_MERCHANDISE'),
  FOOD_AND_BEVERAGES: t('category_FOOD_AND_BEVERAGES'),
  MAINTENANCE: t('category_MAINTENANCE'),
  PROFESSIONAL_SERVICES: t('category_PROFESSIONAL_SERVICES'),
  OTHER: t('category_OTHER'),
}
export const SUPPLIER_PAYMENT_TERM_LABELS: Readonly<Record<SupplierPaymentTerm, string>> = {
  CASH: doc('condition_CASH'), CREDIT: doc('condition_CREDIT'), BOTH: doc('condition_BOTH'),
}
export const SUPPLIER_STATUS_LABELS: Readonly<Record<SupplierStatus, string>> = {
  ACTIVE: common('status_ACTIVE'), INACTIVE: common('status_INACTIVE'),
}
export const creditTermLabel = (days: number) => common('days', { count: days })
