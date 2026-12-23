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

/** Contrato propuesto en docs/api/customers-list.md: si el backend cambia algo, actualizar ambos en el mismo PR. */

/** Cuerpo del `PUT`: reemplaza todos los campos editables; un opcional que no se envía queda vacío. */
export type UpdateCustomerRequest = CreateCustomerRequest & { version: number }

/** Detalle (`GET` y `PUT` por id). A diferencia del alta, que rellena el país, la edición permite vaciarlo. */
export type CustomerDetail = Omit<CustomerBody, 'country'> & {
  country: string | null
  /** Bloqueo optimista: se devuelve tal cual en el `PUT`. */
  version: number
  /** Cadena con 2 decimales; `null` hasta que exista Cuentas por cobrar. */
  outstandingBalance: string | null
}

/** Fila de `GET /companies/{companyId}/customers`. */
export type CustomerListItem = Pick<CustomerDetail,
  'id' | 'customerType' | 'fullName' | 'taxId' | 'primaryPhone' | 'paymentTerm' | 'status' | 'outstandingBalance'> & {
  /**
   * Plazo de crédito del cliente en días. **Propuesto** para facturación (vencimiento sugerido); aún no está en
   * docs/api/customers-list.md. Ausente o `null`: se usa `defaultCreditTermDays` de la configuración.
   */
  creditTermDays?: number | null
}

/** Indicadores del listado. Los de saldo son `null` hasta que exista Cuentas por cobrar. */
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
