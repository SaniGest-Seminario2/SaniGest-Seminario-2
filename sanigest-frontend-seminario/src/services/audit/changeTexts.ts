import { ADJUSTMENT_REASON_LABELS } from '@/services/inventory/stockAdjustments'
import { TRANSFER_STATUS_LABELS } from '@/services/inventory/transfers'
import { categoryLabel, taxTypeLabel } from '@/services/movements/labels'
import { NOTE_KIND_LABELS } from '@/services/purchases/supplierNotes'
import { FORM_LABELS } from '@/services/reports/taxFilings'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, trimPercent } from '@/shared/lib/businessDate'
import { countryName } from '@/shared/lib/countries'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { unitLabel } from '@/services/products/units'
import type { AuditChange, AuditLogEntry } from '@/types/audit'
import { CATEGORY_LABELS, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, FISCAL_RECEIPT_LABELS, PAYMENT_TERM_LABELS } from '@/types/customers'
import { PAYMENT_CONDITION_LABELS, PAYMENT_STATUS_LABELS, RECEIPT_TYPE_LABELS } from '@/types/documents'
import { INCOME_TYPE_LABELS } from '@/types/invoices'
import { ROLE_LABELS } from '@/types/membership'
import { ACCOUNT_TYPE_LABELS, type MoneyAccount } from '@/types/moneyAccounts'
import { MOVEMENT_CATEGORIES, MOVEMENT_TAX_TYPES, TYPE_LABELS as MOVEMENT_TYPE_LABELS } from '@/types/movements'
import { PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, SYSTEM_CATEGORY_LABELS, TRACKING_LABELS, type ProductUnit } from '@/types/products'
import {
  ASSET_CATEGORY_LABELS, COST_TYPE_LABELS, EXPENSE_CATEGORY_LABELS, PAYMENT_STATUS_LABELS as PURCHASE_PAYMENT_STATUS_LABELS,
  PURCHASE_TYPE_LABELS, RECEIPT_TYPE_LABELS as PURCHASE_RECEIPT_LABELS, RECEPTION_STATUS_LABELS,
} from '@/types/purchases'
import { QUOTE_STATUS_LABELS } from '@/types/quotes'
import { FREQUENCY_LABELS, RECURRING_STATUS_LABELS } from '@/types/recurringInvoices'
import { PAYMENT_METHOD_LABELS } from '@/types/sharedLedger'
import { PLAN_LABELS } from '@/types/subscription'
import { SUPPLIER_CATEGORY_LABELS, SUPPLIER_STATUS_LABELS, SUPPLY_TYPE_LABELS } from '@/types/suppliers'
import { parseLine } from './lineText'

const t = translator('audit')
const common = translator('common')
const doc = translator('documents')
const products = translator('products')

/** What the log stores as an id; `null` if it is not known. */
export type AuditNames = { warehouse: (id: string) => string | null; account: (id: string) => string | null }

type Labels = Readonly<Record<string, string>>
type Format = (value: string, names: AuditNames) => string

const fromLabels = (labels: Labels): Format => (value) => (Object.hasOwn(labels, value) ? labels[value] : value)
const labelsOf = <T extends string>(codes: readonly T[], label: (code: T) => string): Labels =>
  Object.fromEntries(codes.map((code) => [code, label(code)]))
const yesNo: Format = (value) => common(value === 'true' ? 'yes' : 'no')
const days: Format = (value) => common('days', { count: Number(value) })
const warehouse: Format = (value, names) => names.warehouse(value) ?? common('notAvailable')
const account: Format = (value, names) => names.account(value) ?? common('notAvailable')

const withFormat = (format: Format, ...fields: string[]): Record<string, Format> => Object.fromEntries(fields.map((field) => [field, format]))

/** `BOX: 12 (746001); PACKAGE: 6`: each unit with how many it holds and its barcode. */
const OTHER_UNIT = new RegExp(`\\b(${Object.keys(PRODUCT_UNIT_LABELS).join('|')}): (\\d+(?:\\.\\d+)?)`, 'g')

/** How each field is written; one that is not here is shown as it comes. */
const FORMATS: Readonly<Record<string, Format>> = {
  ...withFormat(formatMoney, 'amount', 'averageCost', 'balance', 'cost', 'credited', 'debited', 'discount', 'goodsAmount', 'inventoryValue', 'isrWithheld',
    'itbis', 'itbisProportional', 'itbisToCost', 'itbisWithheld', 'legalTip', 'otherTaxes', 'price', 'refunded', 'selectiveTax', 'servicesAmount',
    'settled', 'startingBalance', 'subtotal', 'total'),
  ...withFormat(formatBusinessDate, 'closedThrough', 'date', 'documentDate', 'dueDate', 'endDate', 'filedOn', 'issueDate', 'nextDate', 'noteDate',
    'paymentDate', 'receptionDate', 'startingDate', 'validUntil'),
  ...withFormat(yesNo, 'active', 'autoRenew', 'availableForPurchase', 'availableForSale', 'enabled', 'isDefault', 'restocked', 'taxExempt',
    'trackInventory', 'upgrade'),
  ...withFormat(formatQuantity, 'maxStock', 'minStock'),
  ...withFormat(formatTaxId, 'customerTaxId', 'taxId'),
  ...withFormat(days, 'creditDays', 'creditTermDays'),
  ...withFormat(warehouse, 'fromWarehouseId', 'toWarehouseId', 'warehouseId'),
  ...withFormat(account, 'accountId', 'destinationAccountId', 'paymentAccountId', 'refundAccountId'),
  ...withFormat(fromLabels(PAYMENT_METHOD_LABELS), 'paymentMethod', 'refundMethod'),
  ...withFormat(fromLabels(PLAN_LABELS), 'nextPlan', 'plan'),
  adjustmentReason: fromLabels(ADJUSTMENT_REASON_LABELS),
  assetCategory: fromLabels(ASSET_CATEGORY_LABELS),
  costType: fromLabels(COST_TYPE_LABELS),
  country: countryName,
  expenseCategory: fromLabels(EXPENSE_CATEGORY_LABELS),
  form: fromLabels(FORM_LABELS),
  frequency: fromLabels(FREQUENCY_LABELS),
  incomeType: fromLabels(INCOME_TYPE_LABELS),
  paymentCondition: fromLabels(PAYMENT_CONDITION_LABELS),
  paymentStatus: fromLabels(PAYMENT_STATUS_LABELS),
  paymentTerm: fromLabels(PAYMENT_TERM_LABELS),
  receiptType: fromLabels(RECEIPT_TYPE_LABELS),
  receptionStatus: fromLabels(RECEPTION_STATUS_LABELS),
  role: fromLabels(ROLE_LABELS),
  supplyType: fromLabels(SUPPLY_TYPE_LABELS),
  taxRate: (value) => `${trimPercent(value)}%`,
  taxType: fromLabels(labelsOf(MOVEMENT_TAX_TYPES, (code) => taxTypeLabel(code))),
  tracking: fromLabels(TRACKING_LABELS),
  unit: fromLabels(PRODUCT_UNIT_LABELS),
  units: (value) => value.replace(OTHER_UNIT, (_, unit: ProductUnit, factor: string) => unitLabel(unit, factor)),
  warrantyMonths: (value) => products('warrantyLength', { count: Number(value) }),
}

const SYSTEM_ACCOUNTS = ['GENERAL_CASH', 'PETTY_CASH', 'CARDS_RECEIVABLE'] as const satisfies readonly NonNullable<MoneyAccount['nameCode']>[]

/** The same field has other codes depending on what the record is. */
const FORMATS_BY_RECORD: Readonly<Record<string, Readonly<Record<string, Format>>>> = {
  SALES_INVOICE: { status: fromLabels({ DRAFT: doc('draft'), ISSUED: t('status_ISSUED'), OPENING_BALANCE: t('status_OPENING_BALANCE') }) },
  QUOTE: { status: fromLabels(QUOTE_STATUS_LABELS) },
  RECURRING_INVOICE: { status: fromLabels(RECURRING_STATUS_LABELS) },
  PURCHASE: {
    status: fromLabels({ DRAFT: doc('draft'), REGISTERED: t('status_REGISTERED'), OPENING_BALANCE: t('status_OPENING_BALANCE') }),
    type: fromLabels(PURCHASE_TYPE_LABELS),
    receiptType: fromLabels(PURCHASE_RECEIPT_LABELS),
    paymentStatus: fromLabels(PURCHASE_PAYMENT_STATUS_LABELS),
  },
  SUPPLIER_NOTE: { type: fromLabels(NOTE_KIND_LABELS) },
  MONEY_MOVEMENT: { type: fromLabels(MOVEMENT_TYPE_LABELS), category: fromLabels(labelsOf(MOVEMENT_CATEGORIES, (code) => categoryLabel(code))) },
  MONEY_ACCOUNT: {
    type: fromLabels(ACCOUNT_TYPE_LABELS),
    name: fromLabels(labelsOf(SYSTEM_ACCOUNTS, (nameCode) => accountLabel({ name: null, nameCode }))),
  },
  CUSTOMER: {
    status: fromLabels(CUSTOMER_STATUS_LABELS), type: fromLabels(CUSTOMER_TYPE_LABELS), category: fromLabels(CATEGORY_LABELS),
    receiptType: fromLabels(FISCAL_RECEIPT_LABELS),
  },
  SUPPLIER: { status: fromLabels(SUPPLIER_STATUS_LABELS), category: fromLabels(SUPPLIER_CATEGORY_LABELS) },
  PRODUCT: { status: fromLabels(PRODUCT_STATUS_LABELS), type: fromLabels(PRODUCT_TYPE_LABELS), category: fromLabels(SYSTEM_CATEGORY_LABELS) },
  STOCK_TRANSFER: { status: fromLabels(TRANSFER_STATUS_LABELS) },
}

/** `lines.<product>`, `received.<product>` and `returned.<product>`: one field per line of the document. */
const LINE_GROUPS = { lines: 'lineOf', received: 'receivedOf', returned: 'returnedOf' } as const

function lineGroupOf(field: string): (typeof LINE_GROUPS)[keyof typeof LINE_GROUPS] | null {
  const group = field.slice(0, Math.max(field.indexOf('.'), 0))
  return Object.hasOwn(LINE_GROUPS, group) ? LINE_GROUPS[group as keyof typeof LINE_GROUPS] : null
}

export function fieldLabel({ field, before, after }: AuditChange): string {
  const group = lineGroupOf(field)
  if (group) return t(group, { product: parseLine(after ?? before ?? '').product })
  // A field this version does not know yet gets a general name, never its code.
  return t(`field_${field as 'total'}`, { defaultValue: t('otherField') })
}

export function valueText(field: string, value: string, documentType: string | null, names: AuditNames): string {
  if (lineGroupOf(field)) return parseLine(value).detail || value
  const ofRecord = documentType !== null && Object.hasOwn(FORMATS_BY_RECORD, documentType) ? FORMATS_BY_RECORD[documentType] : {}
  const format = ofRecord[field] ?? (Object.hasOwn(FORMATS, field) ? FORMATS[field] : undefined)
  return format ? format(value, names) : value
}

/** It changed, and for privacy the log does not say from what to what. */
export const isHidden = ({ before, after }: AuditChange) => before === null && after === null

/** Something appeared or disappeared whole: there is nothing to compare. */
export const isOneSided = ({ changes }: Pick<AuditLogEntry, 'changes'>) =>
  changes.every(({ before }) => before === null) || changes.every(({ after }) => after === null)
