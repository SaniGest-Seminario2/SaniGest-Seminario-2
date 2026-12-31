import type { FiscalReceiptType } from '@/features/customers/model/types'
import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { CashPaymentInput } from '@/features/shared-ledger/model/cashPayment'
import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('invoices')
const doc = translator('documents')

/**
 * Invoicing contract (billing-service). See ../api/contract.md: if something changes, this file and
 * that document are updated in the same PR.
 */

export type InvoiceStatus = InvoiceDetail['status']
/** Accounts receivable moves it; `null` in drafts, which create no receivable. */
export type PaymentStatus = NonNullable<InvoiceDetail['paymentStatus']>
export type ReceiptType = InvoiceDetail['receiptType']
export type PaymentCondition = InvoiceDetail['paymentCondition']
/** Income type declared in the 607, in the order of the DGII's codes. */
export const INCOME_TYPES = ['OPERATIONS', 'FINANCIAL', 'EXTRAORDINARY', 'RENTAL', 'ASSET_SALE', 'OTHER'] as const
export type IncomeType = (typeof INCOME_TYPES)[number]

/** Status filter of the list: the payment one of the issued ones, or the drafts. */
export type InvoiceStatusFilter = 'DRAFT' | PaymentStatus

/** Money: string with 2 decimals. Quantities and percentages: decimal string (`"2.5"`, `"10.00"`). */
export type InvoiceLineInput = {
  /** ACTIVE product or service from the catalog. */
  productId: string
  quantity: string
  /** Sale price without ITBIS. */
  unitPrice: string
  /** 0–100. Optional: it is not sent if empty. */
  discountPercent?: string
  /** Of a product controlled by lot; without it, what expires first. Not in quotes nor recurring invoices. */
  lot?: string
  /** Of a product with serial numbers, one for each unit; a draft may lack them. Not in quotes nor recurring invoices. */
  serials?: string[]
  /** ITBIS in % (`"18.00"`). Exempt: `"0.00"` with `itbisExempt: true`. */
  itbisRate: string
  /** Exempt operation (not taxed), different from the one taxed at rate 0. It is only sent if it is `true`. */
  itbisExempt?: true
}

/** Body of the `POST`. The client never sends the NCF: the server assigns it when issuing. */
export type CreateInvoiceRequest = CashPaymentInput & {
  /** Where the goods come from. Without it, the company's default warehouse. */
  warehouseId?: string
  customerId: string
  receiptType: ReceiptType
  paymentCondition: PaymentCondition
  /** Business date `YYYY-MM-DD`. */
  issueDate: string
  /** Required with `CREDIT` and ≥ `issueDate`; it is not sent with `CASH`. */
  dueDate?: string
  notes?: string
  /** Without it, `OPERATIONS`. */
  incomeType?: IncomeType
  /** They are added to the total. */
  taxes?: AddedTaxes
  /** The button used: "Guardar borrador" or "Emitir factura". */
  status: InvoiceStatus
  lines: InvoiceLineInput[]
}
export type UpdateInvoiceRequest = CreateInvoiceRequest & { version: number }

export type InvoiceLine = Schemas['InvoiceLineBody']

/** What the DGII requires of the company on the printed document, besides the name and the RNC; `email`, if the company shows it. */
export type IssuerDetails = Schemas['IssuerDetailsBody']

export type InvoiceDetail = Schemas['InvoiceBody']

/**
 * `PENDING`: not sent yet or the DGII does not respond (it is retried on its own). `IN_PROCESS`: received, the
 * result is missing. `REJECTED`: without fiscal validity; it is corrected and resent with another e-NCF.
 */
export type ElectronicStatus = ElectronicInvoice['status']
export type ElectronicInvoice = Schemas['ElectronicInvoiceBody']

/** The DGII's response arrives in the background: while it is missing, it is queried every `POLL_MS`. */
export const POLL_MS = 3000
export const isWaiting = (e: ElectronicInvoice) => e.status === 'PENDING' || e.status === 'IN_PROCESS'

/** Row of `GET /companies/{companyId}/invoices`. */
export type InvoiceSummary = Schemas['InvoiceListItemBody']

/** Indicators over **all** the invoices in the filter (not only the page), without drafts and net of credit notes. */
export type InvoicesTotals = Schemas['InvoiceTotalsBody']

export type InvoicesPage = Schemas['InvoicePageBody']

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
/** In the order of the "Estado" filter. */
export const STATUS_FILTERS = ['DRAFT', ...PAYMENT_STATUSES] as const satisfies readonly InvoiceStatusFilter[]
export const RECEIPT_TYPES = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL', 'REGIMEN_ESPECIAL', 'GUBERNAMENTAL'] as const satisfies readonly ReceiptType[]
export const PAYMENT_CONDITIONS = ['CASH', 'CREDIT'] as const satisfies readonly PaymentCondition[]

export const PAYMENT_STATUS_LABELS: Readonly<Record<PaymentStatus, string>> = {
  PAID: doc('paymentStatus_PAID'), PENDING: doc('paymentStatus_PENDING'), PARTIAL: doc('paymentStatus_PARTIAL'),
}
/** A fully credited invoice. */
export const ANNULLED_LABEL = doc('annulled')
export const STATUS_FILTER_LABELS: Readonly<Record<InvoiceStatusFilter, string>> = { DRAFT: doc('draft'), ...PAYMENT_STATUS_LABELS }
export const RECEIPT_TYPE_LABELS: Readonly<Record<ReceiptType, string>> = {
  CONSUMIDOR_FINAL: doc('receiptType_CONSUMIDOR_FINAL'), CREDITO_FISCAL: doc('receiptType_CREDITO_FISCAL'),
  REGIMEN_ESPECIAL: doc('receiptType_REGIMEN_ESPECIAL'), GUBERNAMENTAL: doc('receiptType_GUBERNAMENTAL'),
}
export const ELECTRONIC_STATUS_LABELS: Readonly<Record<ElectronicStatus, string>> = {
  PENDING: doc('electronic_PENDING'), IN_PROCESS: doc('electronic_IN_PROCESS'), ACCEPTED: doc('electronic_ACCEPTED'),
  ACCEPTED_CONDITIONAL: doc('electronic_ACCEPTED_CONDITIONAL'), REJECTED: doc('electronic_REJECTED'),
}
export const PAYMENT_CONDITION_LABELS: Readonly<Record<PaymentCondition, string>> = {
  CASH: doc('condition_CASH'), CREDIT: doc('condition_CREDIT'),
}
export const INCOME_TYPE_LABELS: Readonly<Record<IncomeType, string>> = {
  OPERATIONS: doc('income_OPERATIONS'), FINANCIAL: doc('income_FINANCIAL'), EXTRAORDINARY: doc('income_EXTRAORDINARY'),
  RENTAL: doc('income_RENTAL'), ASSET_SALE: doc('income_ASSET_SALE'), OTHER: doc('income_OTHER'),
}
export const INCOME_TYPE_OPTIONS = INCOME_TYPES.map((value) => ({ value, label: INCOME_TYPE_LABELS[value] }))
export const INCOME_TYPE_HINT = t('incomeTypeHint')
/** NCF series of each receipt (the DGII's Norma General 06-2018). */
export const NCF_SERIES: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'B01', CONSUMIDOR_FINAL: 'B02', REGIMEN_ESPECIAL: 'B14', GUBERNAMENTAL: 'B15',
}
/** The usual receipt of the customer's record. */
export const RECEIPT_TYPE_OF_CUSTOMER: Readonly<Record<FiscalReceiptType, ReceiptType>> = {
  FINAL_CONSUMER: 'CONSUMIDOR_FINAL', TAX_CREDIT: 'CREDITO_FISCAL', SPECIAL_REGIME: 'REGIMEN_ESPECIAL', GOVERNMENTAL: 'GUBERNAMENTAL',
}

export type InvoiceUsage = Schemas['InvoiceUsageBody']
