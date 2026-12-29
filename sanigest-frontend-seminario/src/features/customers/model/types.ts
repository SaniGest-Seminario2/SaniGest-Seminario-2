import { translator } from '@/shared/i18n'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

export type CustomerType = 'INDIVIDUAL' | 'LEGAL_ENTITY'
export type FiscalReceiptType = 'FINAL_CONSUMER' | 'TAX_CREDIT' | 'SPECIAL_REGIME' | 'GOVERNMENTAL'
export type PaymentTerm = 'CASH' | 'CREDIT' | 'BOTH'
export type CustomerCategory = 'REGULAR' | 'FREQUENT' | 'WHOLESALE' | 'CORPORATE'
export type CustomerStatus = 'ACTIVE' | 'INACTIVE'

/** Solo las propiedades con valor: el gateway rechaza las no permitidas y los valores por defecto los pone el servidor. */
export type CreateCustomerRequest = {
  customerType: CustomerType
  fullName: string
  taxId?: string
  primaryPhone?: string
  secondaryPhone?: string
  email?: string
  address?: string
  province?: string
  municipality?: string
  country?: string
  fiscalReceiptType?: FiscalReceiptType
  paymentTerm?: PaymentTerm
  category?: CustomerCategory
  status?: CustomerStatus
  notes?: string
}

export type CustomerBody = {
  id: string
  companyId: number
  customerType: CustomerType
  fullName: string
  taxId: string | null
  primaryPhone: string | null
  email: string | null
  secondaryPhone: string | null
  address: string | null
  province: string | null
  municipality: string | null
  country: string
  fiscalReceiptType: FiscalReceiptType
  paymentTerm: PaymentTerm
  category: CustomerCategory
  status: CustomerStatus
  notes: string | null
  createdBy: string
  createdAt: string | null
  updatedAt: string | null
}

/**
 * Listado y ficha: contrato oficial en docs/invoice-api.md (sección de clientes) y, la edición, docs/customer-api.md
 * del backend. El resumen sigue siendo el contrato propuesto de docs/api/customers-list.md: solo existe en el mock.
 */

/** Cuerpo del `PUT`: reemplaza todos los campos editables; un opcional que no se envía queda vacío. */
export type UpdateCustomerRequest = CreateCustomerRequest & { version: number }

/**
 * Ficha (`GET` por id): el mismo cuerpo que el alta. El servidor puede omitir los campos vacíos en lugar de enviarlos
 * como `null`; también por eso los textos opcionales pueden faltar.
 */
export type CustomerDetail = Omit<CustomerBody, 'country'> & {
  country: string | null
  /** Bloqueo optimista del `PUT`. */
  version: number
  /** No se usa: el saldo se pide a `/receivables/customer-balances` (customer-service no conoce las facturas). */
  outstandingBalance?: string | null
}

/** Fila de `GET /companies/{companyId}/customers`. `outstandingBalance` es siempre `null`: ver `getCustomerBalances`. */
export type CustomerListItem = Pick<CustomerBody,
  'id' | 'customerType' | 'fullName' | 'taxId' | 'primaryPhone' | 'paymentTerm' | 'status'> & {
  outstandingBalance: string | null
}

/** Indicadores del listado (propuesto, solo en el mock). Los de saldo son `null` hasta que exista Cuentas por cobrar. */
export type CustomersSummary = {
  totalCustomers: number
  activeCustomers: number
  customersWithBalance: number | null
  outstandingBalance: string | null
}

export type CustomerListParams = {
  companyId: number
  page?: number
  size?: number
  q?: string
  status?: CustomerStatus
  sort?: 'name,asc' | 'createdAt,desc'
}

/**
 * `q` busca en nombre, correo y teléfono y, si son solo dígitos, en el documento. Distingue acentos ("Angel" no
 * encuentra "Ángel"): limitación de customer-service (no hay columna normalizada). TODO(backend): búsqueda sin acentos.
 */
export const CUSTOMER_SEARCH_PLACEHOLDER = translator('pickers')('customerSearchPlaceholder')

export const CUSTOMER_TYPE_LABELS: Readonly<Record<CustomerType, string>> = {
  INDIVIDUAL: t('type_INDIVIDUAL'),
  LEGAL_ENTITY: t('type_LEGAL_ENTITY'),
}
export const FISCAL_RECEIPT_LABELS: Readonly<Record<FiscalReceiptType, string>> = {
  FINAL_CONSUMER: t('receipt_FINAL_CONSUMER'),
  TAX_CREDIT: t('receipt_TAX_CREDIT'),
  SPECIAL_REGIME: t('receipt_SPECIAL_REGIME'),
  GOVERNMENTAL: t('receipt_GOVERNMENTAL'),
}
/** Serie NCF de cada comprobante; los que exigen el documento del cliente están en `TAX_ID_REQUIRED`. */
export const FISCAL_RECEIPT_SERIES: Readonly<Record<FiscalReceiptType, string>> = {
  FINAL_CONSUMER: 'B02',
  TAX_CREDIT: 'B01',
  SPECIAL_REGIME: 'B14',
  GOVERNMENTAL: 'B15',
}
export const TAX_ID_REQUIRED: ReadonlySet<FiscalReceiptType> = new Set(['TAX_CREDIT', 'SPECIAL_REGIME', 'GOVERNMENTAL'])
export const PAYMENT_TERM_LABELS: Readonly<Record<PaymentTerm, string>> = {
  CASH: doc('condition_CASH'), CREDIT: doc('condition_CREDIT'), BOTH: doc('condition_BOTH'),
}
export const CATEGORY_LABELS: Readonly<Record<CustomerCategory, string>> = {
  REGULAR: t('category_REGULAR'),
  FREQUENT: t('category_FREQUENT'),
  WHOLESALE: t('category_WHOLESALE'),
  CORPORATE: t('category_CORPORATE'),
}
export const CUSTOMER_STATUS_LABELS: Readonly<Record<CustomerStatus, string>> = {
  ACTIVE: common('status_ACTIVE'), INACTIVE: common('status_INACTIVE'),
}
