import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('suppliers')
const common = translator('common')
const doc = translator('documents')

/** Contract in docs/api/suppliers.md: if the backend changes something, update both in the same PR. */

export type SupplyType = SupplierBody['supplyType']
export type SupplierCategory = NonNullable<SupplierBody['category']>
export type SupplierPaymentTerm = SupplierBody['paymentTerm']
export type CreditTermDays = NonNullable<SupplierBody['creditTermDays']>
export type SupplierStatus = SupplierBody['status']

/** Only the properties with a value: the server sets the default values. */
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

export type SupplierBody = Schemas['SupplierBody']

/** Body of the `PUT`: it replaces all the editable fields; an optional one that is not sent becomes empty. */
export type UpdateSupplierRequest = CreateSupplierRequest & { version: number }

/** Detail (`GET` and `PUT` by id). */
export type SupplierDetail = Schemas['SupplierDetailBody']

/** Row of `GET /companies/{companyId}/suppliers`. */
export type SupplierListItem = Schemas['SupplierListItemBody']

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
/** Fixed list for now: the category administration is left for later. */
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
