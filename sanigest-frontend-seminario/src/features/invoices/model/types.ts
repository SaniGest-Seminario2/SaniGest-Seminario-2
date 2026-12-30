import type { FiscalReceiptType } from '@/features/customers/model/types'
import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { CashPaymentDetail, CashPaymentInput } from '@/features/shared-ledger/model/cashPayment'
import type { Amounts } from '@/shared/lib/decimal'
import type { ProductType, ProductUnit } from '@/features/products/model/types'
import { translator } from '@/shared/i18n'

const t = translator('invoices')
const doc = translator('documents')

/**
 * Invoicing contract (billing-service). See ../api/contract.md: if something changes, this file and
 * that document are updated in the same PR.
 */

export type InvoiceStatus = 'DRAFT' | 'ISSUED'
/** Accounts receivable moves it; `null` in drafts, which create no receivable. */
export type PaymentStatus = 'PAID' | 'PENDING' | 'PARTIAL'
export type ReceiptType = 'CONSUMIDOR_FINAL' | 'CREDITO_FISCAL' | 'REGIMEN_ESPECIAL' | 'GUBERNAMENTAL'
export type PaymentCondition = 'CASH' | 'CREDIT'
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
  /** ITBIS in % (`"18.00"`). Exempt: `"0.00"` with `itbisExempt: true`. */
  itbisRate: string
  /** Exempt operation (not taxed), different from the one taxed at rate 0. It is only sent if it is `true`. */
  itbisExempt?: true
}

/** Body of the `POST`. The client never sends the NCF: the server assigns it when issuing. */
export type CreateInvoiceRequest = CashPaymentInput & {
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

export type InvoiceLine = Amounts & {
  productId: string
  /** Name and type stored when writing: they do not change if the catalog is edited later. */
  productName: string
  productType: ProductType
  /** Unit of measure when saved; `null` in the ones from before it was stored. */
  unit: ProductUnit | null
  quantity: string
  unitPrice: string
  discountPercent: string
  itbisRate: string
  itbisExempt: boolean
}

/** What the DGII requires of the company on the printed document, besides the name and the RNC; `email`, if the company shows it. */
export type IssuerDetails = {
  legalName: string | null; address: string | null; municipality: string | null; province: string | null; email: string | null
}

export type InvoiceDetail = CashPaymentDetail & {
  id: string
  companyId: number
  /** `FAC-000123`: internal sequence number, in drafts too. */
  number: string
  status: InvoiceStatus
  receiptType: ReceiptType
  /** Tax receipt assigned when issuing (`B0100000001`); `null` in a draft. */
  ncf: string | null
  customerId: string
  /** Name and document stored when writing. */
  customerName: string
  customerTaxId: string | null
  /** Who issues it, stored when issuing; `null` in a draft and in those issued before it was stored. */
  issuerName: string | null
  issuerTaxId: string | null
  /** Like `issuerName`; `null` also in those issued before they were stored. */
  issuer: IssuerDetails | null
  /** Expiry of the NCF's sequence; `null` if it does not expire. */
  ncfExpiresOn: string | null
  paymentCondition: PaymentCondition
  issueDate: string
  dueDate: string | null
  notes: string | null
  lines: InvoiceLine[]
  incomeType: IncomeType
  /** Inside `totals.total`. */
  taxes: AddedTaxes
  /** Amounts calculated by the server (rounding rule in contract.md). */
  totals: Amounts
  /** Outstanding balance and collection status: accounts receivable moves them. In a draft, `"0.00"` and `null`. */
  balance: string
  paymentStatus: PaymentStatus | null
  version: number
  createdAt: string
  updatedAt: string
  /** Sum of its credit notes. What was collected is `totals.total − credited − balance`. */
  credited: string
  /** What the customer withheld in their payments: it settles the invoice without money coming in. */
  isrWithheld: string
  itbisWithheld: string
  /** Submission to the DGII; `null` if it is not electronic (or is a draft). */
  electronic: ElectronicInvoice | null
  /** Quote it came from: its prices are respected when editing the draft. */
  quote: { id: string; number: string } | null
  /** Recurring invoice that created it: its prices are respected too. */
  recurringInvoiceId: string | null
}

/**
 * `PENDING`: not sent yet or the DGII does not respond (it is retried on its own). `IN_PROCESS`: received, the
 * result is missing. `REJECTED`: without fiscal validity; it is corrected and resent with another e-NCF.
 */
export type ElectronicStatus = 'PENDING' | 'IN_PROCESS' | 'ACCEPTED' | 'ACCEPTED_CONDITIONAL' | 'REJECTED'
export type ElectronicInvoice = {
  status: ElectronicStatus
  /** Reason for the rejection, remark or why it is still pending. */
  message: string | null
  securityCode: string | null
  /** Content of the printed invoice's QR. */
  qrUrl: string | null
  signedAt: string | null
  /** Issued with the simulated DGII: without fiscal validity. */
  simulated: boolean
}

/** The DGII's response arrives in the background: while it is missing, it is queried every `POLL_MS`. */
export const POLL_MS = 3000
export const isWaiting = (e: ElectronicInvoice) => e.status === 'PENDING' || e.status === 'IN_PROCESS'

/** Row of `GET /companies/{companyId}/invoices`. */
export type InvoiceSummary = Pick<InvoiceDetail,
  'id' | 'number' | 'customerId' | 'customerName' | 'issueDate' | 'dueDate' | 'paymentCondition' | 'balance' | 'paymentStatus' | 'status' | 'credited'> & {
  total: string
  electronicStatus: ElectronicStatus | null
}

/** Indicators over **all** the invoices in the filter (not only the page), without drafts and net of credit notes. */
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
  /** `null` without `SALES_READ`: they are the whole company's sales. */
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

export type InvoiceUsage = { used: number; max: number | null }
