import type { Path } from 'react-hook-form'
import { z } from 'zod'
import {
  addedTaxesFormValues, addedTaxesOf, addedTaxesShape, hasAddedTaxes, type AddedTaxesFormValues,
} from '@/services/shared-ledger/addedTaxes'
import { CASH_PAYMENT_FIELDS, cashPaymentShape, cashPaymentValues, type CashPaymentValues } from '@/services/shared-ledger/cashPayment'
import { EXEMPT } from '@/types/products'
import { DATE_MESSAGE, isPercent, moneyField, PERCENT_MESSAGE, quantityField } from '@/shared/forms/decimalFields'
import { optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/lib/businessDate'
import { translator } from '@/shared/i18n'
import { calculateLineAmounts, taxableOf, toCents } from '@/shared/lib/decimal'
import { INCOME_TYPES, type IncomeType } from '@/types/invoices'
import { PAYMENT_CONDITIONS, RECEIPT_TYPES, type PaymentCondition, type ReceiptType } from '@/types/documents'

const t = translator('invoices')
const doc = translator('documents')

export const MAX_LINES = 200
export const NOTES_MAX = 1000

export const CUSTOMER_REQUIRED = t('customerRequired')
export const PRODUCT_REQUIRED = t('itemRequired')
export const DUE_DATE_REQUIRED = t('dueDateRequired')
export const DUE_BEFORE_ISSUE = t('dueBeforeIssue')
export const DUE_NOT_ALLOWED = t('dueNotAllowed')
export const TAX_ID_REQUIRED = t('taxIdRequired')
/** Same text as the server's 400. */
export const SPECIAL_REGIME_RATE = t('specialRegimeRate')
export const TAXES_WITHOUT_NET = t('taxesWithoutNet')
export const LINES_MIN = t('linesMin')
export const LINES_MAX = t('linesMax', { max: MAX_LINES })

export { EXEMPT }

/** The mockup's options: 18%, 16%, 0% (taxed at rate 0) and Exempt. */
export const ITBIS_OPTIONS = [
  { value: '18.00', label: '18%' },
  { value: '16.00', label: '16%' },
  { value: '0.00', label: '0%' },
  { value: EXEMPT, label: doc('exempt') },
] as const

export const ITBIS_MESSAGE = t('itbisInvalid')
const isItbisOption = (value: string) => ITBIS_OPTIONS.some((option) => option.value === value)

/** Dropdown rate → the one used in the calculation. */
export const rateOf = (itbis: string) => (itbis === EXEMPT ? '0.00' : itbis)

export type InvoiceLineFormValues = {
  productId: string
  /** The one of the quantity and the price. Empty: the product's own. */
  unit?: string
  /** How many of the product's own unit it holds. It is not sent: the server has it. */
  unitFactor?: string
  quantity: string
  unitPrice: string
  /** Somebody set the price by hand instead of leaving the one of the list or the catalog. */
  manualPrice?: boolean
  discountPercent: string
  /** `"18.00"`, `"16.00"`, `"0.00"` or {@link EXEMPT}. */
  itbis: string
  /** One the goods leave from. Empty: the server takes what expires first, or it is not controlled by lot. */
  lot?: string
  /** Of the units that leave, one for each. A draft may lack them. */
  serials?: string[]
}

/**
 * Form values. `customerTaxId` is not sent: it is the RNC or national ID of the chosen customer, to validate the tax
 * credit on the client the same as the server (which checks it again with their record).
 */
export type InvoiceFormValues = CashPaymentValues & {
  customerId: string
  customerTaxId: string
  receiptType: ReceiptType
  paymentCondition: PaymentCondition
  issueDate: string
  dueDate: string
  notes: string
  incomeType: IncomeType
  taxes: AddedTaxesFormValues
  /** Empty: the default one. */
  warehouseId: string
  lines: InvoiceLineFormValues[]
}

/** Lines of an invoice or quote. */
export const saleLinesField = (quantityDecimals: number) => z.array(z.object({
  productId: z.string().min(1, PRODUCT_REQUIRED),
  unit: z.string().optional(),
  unitFactor: z.string().optional(),
  quantity: quantityField(quantityDecimals),
  unitPrice: moneyField(),
  manualPrice: z.boolean().optional(),
  // Empty = without a discount: the payload omits it (the server takes it as 0).
  discountPercent: z.string().trim().refine((value) => value === '' || isPercent(value), PERCENT_MESSAGE),
  itbis: z.string().refine(isItbisOption, ITBIS_MESSAGE),
  lot: z.string().optional(),
  serials: z.array(z.string()).optional(),
}), { error: LINES_MIN }).min(1, LINES_MIN).max(MAX_LINES, LINES_MAX)

/**
 * Contract rules, shared by the form and the mock. `quantityDecimals` comes from the company settings. A draft is
 * validated the same as an issued invoice, except the payment method and the account (`cashPaymentIssues`).
 */
export const invoiceSchema = (quantityDecimals: number) => z.object({
  customerId: z.string().min(1, CUSTOMER_REQUIRED),
  customerTaxId: z.string(),
  receiptType: z.enum(RECEIPT_TYPES, { error: REQUIRED }),
  paymentCondition: z.enum(PAYMENT_CONDITIONS, { error: REQUIRED }),
  issueDate: z.string().refine(isIsoDate, DATE_MESSAGE),
  dueDate: z.string().trim(),
  ...cashPaymentShape,
  notes: optionalText(NOTES_MAX),
  incomeType: z.enum(INCOME_TYPES, { error: REQUIRED }),
  taxes: z.object(addedTaxesShape),
  warehouseId: z.string(),
  lines: saleLinesField(quantityDecimals),
}).superRefine((values, context) => {
  const addProblem = (path: string, message: string) => context.addIssue({ code: 'custom', path: [path], message })
  if (values.paymentCondition === 'CREDIT') {
    if (values.dueDate === '') addProblem('dueDate', DUE_DATE_REQUIRED)
    else if (!isIsoDate(values.dueDate)) addProblem('dueDate', DATE_MESSAGE)
    else if (isIsoDate(values.issueDate) && values.dueDate < values.issueDate) addProblem('dueDate', DUE_BEFORE_ISSUE)
  } else if (values.dueDate !== '') addProblem('dueDate', DUE_NOT_ALLOWED)
  if (values.receiptType === 'REGIMEN_ESPECIAL') {
    values.lines.forEach((line, index) => {
      if (rateOf(line.itbis) !== '0.00') context.addIssue({ code: 'custom', path: ['lines', index, 'itbis'], message: SPECIAL_REGIME_RATE })
    })
  }
  if (values.receiptType !== 'CONSUMIDOR_FINAL' && values.customerId !== '' && values.customerTaxId.trim() === '') addProblem('receiptType', TAX_ID_REQUIRED)
  const hasNet = values.lines.some((line) => toCents(taxableOf(calculateLineAmounts({
    quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent || '0', itbisRate: '0',
  }))) > 0n)
  if (hasAddedTaxes(addedTaxesOf(values.taxes)) && !hasNet) context.addIssue({ code: 'custom', path: ['taxes', 'added'], message: TAXES_WITHOUT_NET })
})

export type InvoiceFormOutput = z.output<ReturnType<typeof invoiceSchema>>

/** Document with a customer or product that is no longer active: the server would reject it when saving. */
export const inactiveCustomerNote = (name: string) => t('inactiveCustomer', { name })
export const inactiveProductNote = (name: string) => t('inactiveProduct', { name })

export const emptyInvoiceLine = (itbis: string): InvoiceLineFormValues => ({
  productId: '', quantity: '1', unitPrice: '0.00', discountPercent: '0', itbis,
})

export function invoiceFormDefaults({ issueDate, itbisRate }: { issueDate: string; itbisRate: string }): InvoiceFormValues {
  return {
    customerId: '', customerTaxId: '', receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CASH', issueDate, dueDate: '', notes: '',
    ...cashPaymentValues(),
    incomeType: 'OPERATIONS', taxes: addedTaxesFormValues(), warehouseId: '',
    lines: [emptyInvoiceLine(itbisRate)],
  }
}

const LINE_KEYS = ['productId', 'unit', 'quantity', 'unitPrice', 'manualPrice', 'discountPercent', 'itbis', 'lot', 'serials'] as const

export const LINE_FORM_FIELDS = [
  'lines', ...Array.from({ length: MAX_LINES }, (_, index) => LINE_KEYS.map((key) => `lines.${index}.${key}`)).flat(),
]

/** Fields that can receive a server error; the rest goes to the general notice. */
export const INVOICE_FORM_FIELDS = [
  'customerId', 'receiptType', 'paymentCondition', 'issueDate', 'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'incomeType',
  'taxes.selectiveTax', 'taxes.otherTaxes', 'taxes.legalTip', 'warehouseId', ...LINE_FORM_FIELDS,
] as Path<InvoiceFormValues>[]
