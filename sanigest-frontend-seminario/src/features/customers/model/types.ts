import { translator } from '@/shared/i18n'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

export type CustomerType = 'INDIVIDUAL' | 'LEGAL_ENTITY'
export type FiscalReceiptType = 'FINAL_CONSUMER' | 'TAX_CREDIT' | 'SPECIAL_REGIME' | 'GOVERNMENTAL'
export type PaymentTerm = 'CASH' | 'CREDIT' | 'BOTH'
export type CustomerCategory = 'REGULAR' | 'FREQUENT' | 'WHOLESALE' | 'CORPORATE'
export type CustomerStatus = 'ACTIVE' | 'INACTIVE'

/** Only the properties with a value: the gateway rejects the ones that are not allowed and the server sets the default values. */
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
 * List and record: official contract in docs/invoice-api.md (customers section) and, for the edit, the backend's
 * docs/customer-api.md. The summary is still the proposed contract of docs/api/customers-list.md: it only exists in
 * the mock.
 */

/** Body of the `PUT`: it replaces all the editable fields; an optional one that is not sent becomes empty. */
export type UpdateCustomerRequest = CreateCustomerRequest & { version: number }

/**
 * Record (`GET` by id): the same body as the creation. The server may omit the empty fields instead of sending them
 * as `null`; that is also why the optional texts may be missing.
 */
export type CustomerDetail = Omit<CustomerBody, 'country'> & {
  country: string | null
  /** Optimistic locking of the `PUT`. */
  version: number
  /** It is not used: the balance is requested from `/receivables/customer-balances` (customer-service does not know the invoices). */
  outstandingBalance?: string | null
}

/** Row of `GET /companies/{companyId}/customers`. `outstandingBalance` is always `null`: see `getCustomerBalances`. */
export type CustomerListItem = Pick<CustomerBody,
  'id' | 'customerType' | 'fullName' | 'taxId' | 'primaryPhone' | 'paymentTerm' | 'status'> & {
  outstandingBalance: string | null
}

/** Indicators of the list (proposed, only in the mock). The balance ones are `null` until Cuentas por cobrar exists. */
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
 * `q` searches name, email and phone number and, if it is digits only, the document. It is accent-sensitive ("Angel"
 * does not find "Ángel"): a limitation of customer-service (there is no normalized column). TODO(backend):
 * accent-insensitive search.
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
/** NCF series of each receipt; the ones that require the customer's document are in `TAX_ID_REQUIRED`. */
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
