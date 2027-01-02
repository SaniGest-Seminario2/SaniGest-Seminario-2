import type { CashPaymentInput, WithholdingInput } from './sharedLedger'
import type { Schemas } from './api'
import type { LineAmounts } from '@/shared/lib/decimal'

import { translator } from '@/shared/i18n'
import type { PurchaseType } from './documents'
import type { ProductUnit } from './products'

const t = translator('purchases')
const doc = translator('documents')

/**
 * Contract of purchases and expenses (purchasing-service's purchase.proto): if something
 * changes, this file and the mock (src/mocks/purchases.ts) are updated in the same PR.
 */

export type PurchaseStatus = PurchaseDetail['status']
/** Accounts payable moves it; `null` in drafts, which create no obligation. */
export type PaymentStatus = NonNullable<PurchaseDetail['paymentStatus']>
export type ReceiptType = PurchaseDetail['receiptType']
export type PaymentCondition = PurchaseDetail['paymentCondition']
export type ReceptionStatus = PurchaseReceptions['receptionStatus']
export type ExpenseCategory = NonNullable<PurchaseDetail['expense']>['category']
/** Type of goods and services purchased of the DGII's form 606. */
export type CostType = PurchaseDetail['costType']
export type AssetCategory = NonNullable<PurchaseDetail['assetCategory']>

/** Status filter of the list: the payment one of the registered ones, or the drafts. */
export type PurchaseStatusFilter = PaymentStatus | 'DRAFT'

/** Money: string with 2 decimals. Quantities and percentages: decimal string (`"2.5"`, `"10.00"`). */
export type PurchaseLineInput = {
  productId: string
  /** The one of the quantity and the cost. Without it, the product's own. */
  unit?: ProductUnit
  quantity: string
  unitCost: string
  /** 0–100. Optional: it is not sent if empty. */
  discountPercent?: string
  /** ITBIS in % (`"18.00"`). */
  itbisRate: string
}
export type AssetLineInput = Omit<PurchaseLineInput, 'productId' | 'unit'> & { description: string }
export type ExpenseInput = { category: ExpenseCategory; concept: string; amount: string; itbisRate: string }

type CommonInput = CashPaymentInput & {
  supplierId: string
  /** Business date `YYYY-MM-DD`. */
  documentDate: string
  supplierInvoiceNumber?: string
  receiptType: ReceiptType
  /** It is not sent with `receiptType: OTRO`. */
  ncf?: string
  paymentCondition: PaymentCondition
  /** Required with `CREDIT` and ≥ `documentDate`; it is not sent with `CASH`. */
  dueDate?: string
  notes?: string
  /** Without it, the type's usual one (`defaultCostType`). */
  costType?: CostType
  /** The button used: "Guardar borrador" or "Registrar operación". */
  status: PurchaseStatus
  /** What is withheld when paying; only when registering in cash (on credit it is withheld in each payment). */
  withholding?: WithholdingInput
  /** Without it, the invoice carries none and its ITBIS is fully creditable in advance. */
  taxes?: PurchaseTaxes
}

export type PurchaseVariantInput =
  | { type: 'PURCHASE'; lines: PurchaseLineInput[]; receptionStatus: ReceptionStatus; warehouse?: string; warehouseId?: string }
  | { type: 'ASSET'; lines: AssetLineInput[]; assetCategory: AssetCategory; servicesAmount?: string }
  /** `servicesAmount`: part of the amount without ITBIS that is services. Without it, everything in an expense and nothing in an asset. */
  | { type: 'EXPENSE'; expense: ExpenseInput; servicesAmount?: string }

export type CreatePurchaseRequest = CommonInput & PurchaseVariantInput
export type UpdatePurchaseRequest = CreatePurchaseRequest & { version: number }

/** Amounts calculated by the server (rounding rule in `@/shared/lib/decimal`). */
export type { LineAmounts as Amounts }

export type PurchaseLine = Schemas['PurchaseLineBody']

export type PurchaseDetail = Schemas['PurchaseBody']

export type ReceptionLine = Schemas['ReceptionBody.Line']

/** A delivery received after registering the purchase. */
export type Reception = Schemas['ReceptionBody']

/** A product of the purchase, adding up all its lines. */
export type ReceptionProduct = Schemas['PurchaseReceptionsBody.Product']

/** `GET /companies/{companyId}/purchases/{id}/receptions`: only registered purchases. */
export type PurchaseReceptions = Schemas['PurchaseReceptionsBody']

export type CreateReceptionRequest = {
  /** Where the goods arrive. Without it, the purchase's warehouse. */
  warehouseId?: string
  receptionDate: string
  notes: string | null
  /** A product controlled by lot takes one line for each lot that arrived; one with serial numbers, one line with all of them. */
  lines: { productId: string; quantity: string; lot?: string; expiresOn?: string; serials?: string[] }[]
  purchaseVersion: number
}
export type CreateReceptionResponse = Schemas['RegisteredReceptionBody']

/** Row of `GET /companies/{companyId}/purchases`. */
export type PurchaseSummary = Schemas['PurchaseListItemBody']

/** Indicators over **all** the registered documents in the filter (not only the page), without the drafts and net of supplier notes. */
export type PurchasesTotals = Schemas['PurchaseTotalsBody']

export type PurchasesPage = Schemas['PurchasePageBody']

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

export const PAYMENT_STATUSES = ['PAID', 'PENDING', 'PARTIAL'] as const satisfies readonly PaymentStatus[]
export const STATUS_FILTERS = [...PAYMENT_STATUSES, 'DRAFT'] as const satisfies readonly PurchaseStatusFilter[]
export const RECEIPT_TYPES = ['CREDITO_FISCAL', 'CONSUMO', 'COMPRAS', 'GASTOS_MENORES', 'OTRO'] as const satisfies readonly ReceiptType[]
export const PAYMENT_CONDITIONS = ['CASH', 'CREDIT'] as const satisfies readonly PaymentCondition[]
/** The ones chosen when registering: the receipts of goods set partial, with their quantities. */
export const REGISTRABLE_RECEPTIONS = ['PENDING', 'COMPLETE'] as const satisfies readonly ReceptionStatus[]
export type RegistrableReception = (typeof REGISTRABLE_RECEPTIONS)[number]
export const EXPENSE_CATEGORIES = ['ELECTRICITY', 'RENT', 'TELECOM', 'TRANSPORT', 'MAINTENANCE', 'ADVERTISING',
  'PROFESSIONAL_SERVICES', 'OTHER'] as const satisfies readonly ExpenseCategory[]
export const ASSET_CATEGORIES = ['IT_EQUIPMENT', 'FURNITURE', 'MACHINERY', 'VEHICLES', 'OTHER'] as const satisfies readonly AssetCategory[]
/** In the order of their codes in the 606. */
export const COST_TYPES = ['PERSONNEL', 'WORK_SUPPLIES_SERVICES', 'LEASES', 'FIXED_ASSETS', 'REPRESENTATION', 'OTHER_DEDUCTIONS',
  'FINANCIAL', 'EXTRAORDINARY', 'COST_OF_SALES', 'ASSET_ACQUISITION', 'INSURANCE'] as const satisfies readonly CostType[]

/** Short label (list, filter). */
export const PURCHASE_TYPE_LABELS: Readonly<Record<PurchaseType, string>> = { PURCHASE: t('type_PURCHASE'), EXPENSE: t('type_EXPENSE'), ASSET: t('type_ASSET') }
/** Form option, as in the mockup. */
export const PURCHASE_TYPE_OPTION_LABELS: Readonly<Record<PurchaseType, string>> = {
  PURCHASE: t('option_PURCHASE'), EXPENSE: t('option_EXPENSE'), ASSET: t('option_ASSET'),
}
export const PAYMENT_STATUS_LABELS: Readonly<Record<PaymentStatus, string>> = { PAID: t('status_PAID'), PENDING: t('status_PENDING'), PARTIAL: t('status_PARTIAL') }
export const STATUS_FILTER_LABELS: Readonly<Record<PurchaseStatusFilter, string>> = { ...PAYMENT_STATUS_LABELS, DRAFT: t('status_DRAFT') }
export const RECEIPT_TYPE_LABELS: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: t('receipt_CREDITO_FISCAL'), CONSUMO: t('receipt_CONSUMO'), COMPRAS: t('receipt_COMPRAS'),
  GASTOS_MENORES: t('receipt_GASTOS_MENORES'), OTRO: t('receipt_OTRO'),
}
export const PAYMENT_CONDITION_LABELS: Readonly<Record<PaymentCondition, string>> = { CASH: doc('condition_CASH'), CREDIT: doc('condition_CREDIT') }
export const RECEPTION_STATUS_LABELS: Readonly<Record<ReceptionStatus, string>> = {
  PENDING: t('reception_PENDING'), COMPLETE: t('reception_COMPLETE'), PARTIAL: t('reception_PARTIAL'),
}
export const EXPENSE_CATEGORY_LABELS: Readonly<Record<ExpenseCategory, string>> = {
  ELECTRICITY: t('expense_ELECTRICITY'), RENT: t('expense_RENT'), TELECOM: t('expense_TELECOM'),
  TRANSPORT: t('expense_TRANSPORT'), MAINTENANCE: t('expense_MAINTENANCE'), ADVERTISING: t('expense_ADVERTISING'),
  PROFESSIONAL_SERVICES: t('expense_PROFESSIONAL_SERVICES'), OTHER: t('expense_OTHER'),
}
/** With the code the 606 carries. */
export const COST_TYPE_LABELS: Readonly<Record<CostType, string>> = {
  PERSONNEL: t('cost_PERSONNEL'), WORK_SUPPLIES_SERVICES: t('cost_WORK_SUPPLIES_SERVICES'),
  LEASES: t('cost_LEASES'), FIXED_ASSETS: t('cost_FIXED_ASSETS'), REPRESENTATION: t('cost_REPRESENTATION'),
  OTHER_DEDUCTIONS: t('cost_OTHER_DEDUCTIONS'), FINANCIAL: t('cost_FINANCIAL'),
  EXTRAORDINARY: t('cost_EXTRAORDINARY'), COST_OF_SALES: t('cost_COST_OF_SALES'),
  ASSET_ACQUISITION: t('cost_ASSET_ACQUISITION'), INSURANCE: t('cost_INSURANCE'),
}
export const ASSET_CATEGORY_LABELS: Readonly<Record<AssetCategory, string>> = {
  IT_EQUIPMENT: t('asset_IT_EQUIPMENT'), FURNITURE: t('asset_FURNITURE'), MACHINERY: t('asset_MACHINERY'),
  VEHICLES: t('asset_VEHICLES'), OTHER: t('asset_OTHER'),
}

/** What the 606 asks for about an invoice besides the ITBIS invoiced (the backend's `PurchaseTaxes` and `PurchasePolicy`). */
export type PurchaseTaxes = Schemas['PurchaseTaxesBody']
