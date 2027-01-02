import type { Path } from 'react-hook-form'
import { z } from 'zod'
import {
  CASH_PAYMENT_FIELDS, cashPaymentIssues, cashPaymentShape, cashPaymentValues, type CashPaymentValues,
} from '@/services/shared-ledger/cashPayment'
import {
  withholdingDefaults, WITHHOLDING_FIELDS, withholdingIssues, withholdingShape, type WithholdingBases, type WithholdingValues,
} from '@/services/shared-ledger/withholding'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import {
  AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE, decimalsMessage, isPercent, MONEY_MESSAGE, moneyField, PERCENT_MESSAGE, percentField, QUANTITY_MESSAGE, quantityField,
} from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import {
  ASSET_CATEGORIES, COST_TYPES, EXPENSE_CATEGORIES, PAYMENT_CONDITIONS, RECEIPT_TYPES, REGISTRABLE_RECEPTIONS, type AssetCategory,
  type CostType, type ExpenseCategory, type PaymentCondition, type ReceiptType, type RegistrableReception,
} from '@/types/purchases'
import type { PurchaseType } from '@/types/documents'
import { defaultCostType, defaultNature, NATURES, type PurchaseNature } from '@/services/purchases/costType'
import { itbisExceeded, OVER_ITBIS, taxesFormValues, taxesOf, taxesShape, type TaxesFormValues } from '@/services/purchases/purchaseTaxes'
import { calculateExpense, calculateLine, netAmount, sumAmounts, type LineValues } from '@/services/purchases/purchaseTotals'

const t = translator('purchases')

export const MAX_LINES = 200
export const INVOICE_MAX = 50
export const NOTES_MAX = 1000
export const WAREHOUSE_MAX = 100
export const DESCRIPTION_MAX = 200
export const CONCEPT_MAX = 200

export { DATE_MESSAGE, decimalsMessage, isPercent, MONEY_MESSAGE, PERCENT_MESSAGE, QUANTITY_MESSAGE }
export const DUE_DATE_REQUIRED = t('dueDateRequired')
export const DUE_BEFORE_DOCUMENT = t('dueBeforeDocument')
export const NCF_MESSAGE = t('ncfInvalid')
export const NCF_REQUIRED = t('ncfRequired')
export const RECEPTION_INVALID = t('receptionInvalid')
export const LINES_MIN = t('linesMin')
export const LINES_MAX = t('linesMax', { max: MAX_LINES })
export const ITBIS_MESSAGE = t('itbisInvalid')
export const SERVICES_OVER_NET = t('servicesOverNet')
export const PRODUCT_REQUIRED = t('productRequired')

/** Traditional NCF (`B01` + 8) or electronic (`E31` + 10). */
export const NCF_PATTERN = /^(?:B\d{2}\d{8}|E\d{2}\d{10})$/
const money = moneyField()
const percent = percentField()
/** No invoice charges more than the general rate; less is possible, if the ITBIS is on a part of the amount. */
const itbis = percent.refine((value) => !isPercent(value) || toCents(value) <= 1_800n, ITBIS_MESSAGE)
const quantity = quantityField
const lineAmounts = (decimals: number) => ({
  quantity: quantity(decimals), unitCost: money, discountPercent: percent, itbisRate: itbis,
})
const linesSchema = <T extends z.ZodType>(line: T) => z.array(line, { error: LINES_MIN }).min(1, LINES_MIN).max(MAX_LINES, LINES_MAX)

const common = {
  supplierId: z.string().min(1, REQUIRED),
  documentDate: z.string().refine(isIsoDate, DATE_MESSAGE),
  supplierInvoiceNumber: optionalText(INVOICE_MAX),
  receiptType: z.enum(RECEIPT_TYPES, { error: REQUIRED }),
  ncf: z.string().trim().toUpperCase(),
  paymentCondition: z.enum(PAYMENT_CONDITIONS, { error: REQUIRED }),
  dueDate: z.string().trim(),
  ...cashPaymentShape,
  ...withholdingShape,
  notes: optionalText(NOTES_MAX),
  costType: z.enum(COST_TYPES, { error: REQUIRED }),
  taxes: taxesShape,
}
/** Only in expenses and assets: a purchase is of products, always goods. */
const nature = { nature: z.enum(NATURES, { error: REQUIRED }), servicesAmount: money }

/**
 * Contract rules, shared by the form and the mock. One variant per type (`discriminatedUnion`): the result only
 * carries the chosen type's fields, so what was typed in another type is never sent. `quantityDecimals` comes
 * from the company settings. Registering also requires {@link registrationIssues}.
 */
export const purchaseSchema = (quantityDecimals: number) => z.discriminatedUnion('type', [
  z.object({
    ...common,
    type: z.literal('PURCHASE'),
    lines: linesSchema(z.object({ productId: z.string().min(1, PRODUCT_REQUIRED), unit: z.string().optional(), ...lineAmounts(quantityDecimals) })),
    receptionStatus: z.enum(REGISTRABLE_RECEPTIONS, { error: RECEPTION_INVALID }),
    warehouse: optionalText(WAREHOUSE_MAX),
    warehouseId: z.string(),
  }),
  z.object({
    ...common,
    type: z.literal('ASSET'),
    lines: linesSchema(z.object({
      description: z.string().trim().min(1, REQUIRED).max(DESCRIPTION_MAX, maxLengthMessage(DESCRIPTION_MAX)),
      ...lineAmounts(quantityDecimals),
    })),
    assetCategory: z.enum(ASSET_CATEGORIES, { error: REQUIRED }),
    ...nature,
  }),
  z.object({
    ...common,
    type: z.literal('EXPENSE'),
    expense: z.object({
      category: z.enum(EXPENSE_CATEGORIES, { error: REQUIRED }),
      concept: z.string().trim().min(1, REQUIRED).max(CONCEPT_MAX, maxLengthMessage(CONCEPT_MAX)),
      amount: money,
      itbisRate: itbis,
    }),
    ...nature,
  }),
], { error: t('typeInvalid') }).superRefine((values, context) => {
  const addProblem = (path: string, message: string) => context.addIssue({ code: 'custom', path: [path], message })
  if (values.paymentCondition === 'CREDIT') {
    if (values.dueDate === '') addProblem('dueDate', DUE_DATE_REQUIRED)
    else if (!isIsoDate(values.dueDate)) addProblem('dueDate', DATE_MESSAGE)
    else if (isIsoDate(values.documentDate) && values.dueDate < values.documentDate) addProblem('dueDate', DUE_BEFORE_DOCUMENT)
  }
  if (values.type !== 'PURCHASE' && values.nature === 'BOTH' && toCents(values.servicesAmount) > toCents(netAmount(values))) addProblem('servicesAmount', SERVICES_OVER_NET)
  const itbis = itbisOf(values)
  if (itbisExceeded(taxesOf(values.taxes, itbis), itbis)) {
    context.addIssue({ code: 'custom', path: ['taxes', toCents(values.taxes.itbisToCost) > 0n ? 'itbisToCost' : 'itbisProportional'], message: OVER_ITBIS })
  }
  if (values.receiptType !== 'OTRO' && values.ncf !== '' && !NCF_PATTERN.test(values.ncf)) addProblem('ncf', NCF_MESSAGE)
})

export type PurchaseFormOutput = z.output<ReturnType<typeof purchaseSchema>>

type ItbisSource = { type: 'EXPENSE'; expense: { amount: string; itbisRate: string } } | { type: 'PURCHASE' | 'ASSET'; lines: LineValues[] }
/** ITBIS invoiced. */
export const itbisOf = (itbisSource: ItbisSource) => (itbisSource.type === 'EXPENSE' ? calculateExpense(itbisSource.expense) : sumAmounts(itbisSource.lines.map(calculateLine))).itbis

type WithAmounts = Pick<PurchaseFormValues, 'type' | 'nature' | 'servicesAmount' | 'lines' | 'expense'>

/** What can be withheld when paying in cash: ISR on the services (a purchase is of goods) and ITBIS on the invoiced one. */
export function withholdableOf({ type, nature, servicesAmount, lines, expense }: WithAmounts): WithholdingBases {
  const { itbis } = type === 'EXPENSE' ? calculateExpense(expense) : sumAmounts(lines.map(calculateLine))
  if (type === 'PURCHASE' || nature === 'GOODS') return { isr: '0.00', itbis }
  return { isr: nature === 'BOTH' ? servicesAmount : netAmount(type === 'EXPENSE' ? { type, expense } : { type, lines }), itbis }
}

/**
 * What a draft can leave pending and a registered document cannot (`PurchasePolicy` and `PurchaseFacade`): the NCF, the
 * costs, the payment method and the account if it is in cash, and a date that is not in the future. `today`, in
 * `YYYY-MM-DD`.
 */
export function registrationIssues(values: PurchaseFormOutput, today: string): { path: Path<PurchaseFormValues>; message: string }[] {
  const issues: { path: Path<PurchaseFormValues>; message: string }[] = []
  if (values.documentDate > today) issues.push({ path: 'documentDate', message: DATE_IN_FUTURE })
  if (values.receiptType !== 'OTRO' && values.ncf === '') issues.push({ path: 'ncf', message: NCF_REQUIRED })
  issues.push(...cashPaymentIssues(values))
  if (values.paymentCondition === 'CASH') issues.push(...withholdingIssues(values, withholdableOf(values as unknown as WithAmounts)))
  if (values.type !== 'PURCHASE' && values.nature === 'BOTH' && toCents(values.servicesAmount) === 0n) {
    issues.push({ path: 'servicesAmount', message: AMOUNT_POSITIVE })
  }
  if (values.type === 'EXPENSE') {
    if (toCents(values.expense.amount) === 0n) issues.push({ path: 'expense.amount', message: AMOUNT_POSITIVE })
  } else {
    values.lines.forEach((line, index) => {
      if (toCents(line.unitCost) === 0n) issues.push({ path: `lines.${index}.unitCost`, message: AMOUNT_POSITIVE })
    })
  }
  return issues
}

/** A form line: it has the purchase and asset fields, the schema keeps those of the type. */
export type LineFormValues = {
  productId: string
  /** The one of the quantity and the cost. Empty: the product's own. */
  unit?: string
  /** How many of the product's own unit it holds. It is not sent: the server has it. */
  unitFactor?: string
  description: string
  quantity: string
  unitCost: string
  discountPercent: string
  itbisRate: string
}

/**
 * Form values: all the fields of the three types, so that react-hook-form registers them without changing form.
 * When the type changes the previous type's ones are reset (`typeChanges`).
 */
export type PurchaseFormValues = CashPaymentValues & WithholdingValues & {
  type: PurchaseType
  supplierId: string
  documentDate: string
  supplierInvoiceNumber: string
  receiptType: ReceiptType
  ncf: string
  paymentCondition: PaymentCondition
  dueDate: string
  notes: string
  lines: LineFormValues[]
  receptionStatus: RegistrableReception
  /** Free text from before there were warehouses: it is kept as a note. */
  warehouse: string
  /** Empty: the default one. */
  warehouseId: string
  assetCategory: AssetCategory
  expense: { category: ExpenseCategory; concept: string; amount: string; itbisRate: string }
  costType: CostType
  nature: PurchaseNature
  /** It only counts with `nature: BOTH`. */
  servicesAmount: string
  taxes: TaxesFormValues
}

export const emptyLine = (itbisRate: string): LineFormValues => ({
  productId: '', description: '', quantity: '1', unitCost: '0.00', discountPercent: '0', itbisRate,
})

export const TYPE_FIELDS = ['lines', 'receptionStatus', 'warehouse', 'warehouseId', 'assetCategory', 'expense', 'costType', 'nature', 'servicesAmount'] as const

/** What is specific to each type, empty: what is left when another type is chosen. */
export function typeDefaults(itbisRate: string, type: PurchaseType): Pick<PurchaseFormValues, (typeof TYPE_FIELDS)[number]> {
  return {
    lines: [emptyLine(itbisRate)],
    receptionStatus: 'PENDING',
    warehouse: '',
    warehouseId: '',
    assetCategory: 'IT_EQUIPMENT',
    expense: { category: 'ELECTRICITY', concept: '', amount: '0.00', itbisRate },
    costType: defaultCostType(type, 'ELECTRICITY'),
    nature: defaultNature(type),
    servicesAmount: '0.00',
  }
}

export function purchaseFormDefaults(
  { documentDate, itbisRate, type = 'PURCHASE' }: { documentDate: string; itbisRate: string; type?: PurchaseType },
): PurchaseFormValues {
  return {
    type, supplierId: '', documentDate, supplierInvoiceNumber: '', receiptType: 'CREDITO_FISCAL', ncf: '',
    paymentCondition: 'CASH', dueDate: '', notes: '',
    ...cashPaymentValues(),
    ...withholdingDefaults(),
    taxes: taxesFormValues(),
    ...typeDefaults(itbisRate, type),
  }
}

/** A line has data if something beyond the initial values was chosen or typed. */
export const lineHasData = (line: LineFormValues) =>
  line.productId !== '' || line.description.trim() !== '' || !/^0*(?:\.0*)?$/.test(line.unitCost.replace(/,/g, ''))

const LINE_KEYS = ['productId', 'unit', 'description', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'] as const

/** Fields that can receive a server error; the rest goes to the general notice. */
export const PURCHASE_FORM_FIELDS = [
  'type', 'supplierId', 'documentDate', 'supplierInvoiceNumber', 'receiptType', 'ncf', 'paymentCondition', 'dueDate', ...CASH_PAYMENT_FIELDS, ...WITHHOLDING_FIELDS, 'notes',
  'lines', 'receptionStatus', 'warehouse', 'warehouseId', 'assetCategory', 'costType', 'servicesAmount',
  'taxes.selectiveTax', 'taxes.otherTaxes', 'taxes.legalTip', 'taxes.itbisToCost', 'taxes.itbisProportional',
  'expense.category', 'expense.concept', 'expense.amount', 'expense.itbisRate',
  ...Array.from({ length: MAX_LINES }, (_, index) => LINE_KEYS.map((key) => `lines.${index}.${key}`)).flat(),
] as Path<PurchaseFormValues>[]
