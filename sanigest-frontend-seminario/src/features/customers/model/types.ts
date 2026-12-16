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

export const CUSTOMER_TYPE_LABELS: Readonly<Record<CustomerType, string>> = {
  INDIVIDUAL: 'Persona física',
  LEGAL_ENTITY: 'Persona jurídica',
}
export const FISCAL_RECEIPT_LABELS: Readonly<Record<FiscalReceiptType, string>> = {
  FINAL_CONSUMER: 'Consumidor final',
  TAX_CREDIT: 'Crédito fiscal',
  SPECIAL_REGIME: 'Regímenes especiales',
  GOVERNMENTAL: 'Gubernamental',
}
/** Serie NCF de cada comprobante; los que exigen el documento del cliente están en `TAX_ID_REQUIRED`. */
export const FISCAL_RECEIPT_SERIES: Readonly<Record<FiscalReceiptType, string>> = {
  FINAL_CONSUMER: 'B02',
  TAX_CREDIT: 'B01',
  SPECIAL_REGIME: 'B14',
  GOVERNMENTAL: 'B15',
}
export const TAX_ID_REQUIRED: ReadonlySet<FiscalReceiptType> = new Set(['TAX_CREDIT', 'SPECIAL_REGIME', 'GOVERNMENTAL'])
export const PAYMENT_TERM_LABELS: Readonly<Record<PaymentTerm, string>> = { CASH: 'Contado', CREDIT: 'Crédito', BOTH: 'Ambas' }
export const CATEGORY_LABELS: Readonly<Record<CustomerCategory, string>> = {
  REGULAR: 'Regular',
  FREQUENT: 'Frecuente',
  WHOLESALE: 'Mayorista',
  CORPORATE: 'Corporativo',
}
export const CUSTOMER_STATUS_LABELS: Readonly<Record<CustomerStatus, string>> = { ACTIVE: 'Activo', INACTIVE: 'Inactivo' }
