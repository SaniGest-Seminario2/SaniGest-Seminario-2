import type { Path } from 'react-hook-form'
import { z } from 'zod'
import {
  addedTaxesFormValues, addedTaxesOf, addedTaxesShape, hasAddedTaxes, type AddedTaxesFormValues,
} from '@/features/shared-ledger/model/addedTaxes'
import { CASH_PAYMENT_FIELDS, cashPaymentShape, cashPaymentValues, type CashPaymentValues } from '@/features/shared-ledger/model/cashPayment'
import { EXEMPT } from '@/features/products/model/types'
import { DATE_MESSAGE, isPercent, moneyField, PERCENT_MESSAGE, quantityField } from '@/shared/forms/decimalFields'
import { optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { calculateLineAmounts, taxableOf, toCents } from '@/shared/lib/decimal'
import { INCOME_TYPES, PAYMENT_CONDITIONS, RECEIPT_TYPES, type IncomeType, type PaymentCondition, type ReceiptType } from './types'

export const MAX_LINES = 200
export const NOTES_MAX = 1000

export const CUSTOMER_REQUIRED = 'Selecciona un cliente'
export const PRODUCT_REQUIRED = 'Selecciona un producto o servicio'
export const DUE_DATE_REQUIRED = 'Es obligatoria con pago a crédito'
export const DUE_BEFORE_ISSUE = 'Debe ser igual o posterior a la fecha de emisión'
export const DUE_NOT_ALLOWED = 'No aplica con pago al contado'
export const TAX_ID_REQUIRED = 'El cliente no tiene RNC ni cédula: este comprobante lo exige. Usa Consumidor final o completa su ficha.'
/** Mismo texto que el 400 del servidor. */
export const SPECIAL_REGIME_RATE = 'Con el comprobante de regímenes especiales no se cobra ITBIS: debe ser 0'
export const TAXES_WITHOUT_NET = 'Solo se admiten si la factura tiene un importe mayor que 0'
export const LINES_MIN = 'Agrega al menos un artículo'
export const LINES_MAX = `Como máximo ${MAX_LINES} artículos`

export { EXEMPT }

/** Opciones de la maqueta: 18%, 16%, 0% (gravado a tasa 0) y Exento. */
export const ITBIS_OPTIONS = [
  { value: '18.00', label: '18%' },
  { value: '16.00', label: '16%' },
  { value: '0.00', label: '0%' },
  { value: EXEMPT, label: 'Exento' },
] as const

export const ITBIS_MESSAGE = 'Debe ser 18, 16 o 0'
const isItbisOption = (value: string) => ITBIS_OPTIONS.some((o) => o.value === value)

/** Tasa del desplegable → la que se usa en el cálculo. */
export const rateOf = (itbis: string) => (itbis === EXEMPT ? '0.00' : itbis)

export type InvoiceLineFormValues = {
  productId: string
  quantity: string
  unitPrice: string
  discountPercent: string
  /** `"18.00"`, `"16.00"`, `"0.00"` o {@link EXEMPT}. */
  itbis: string
}

/**
 * Valores del formulario. `customerTaxId` no se envía: es el RNC o cédula del cliente elegido, para validar el crédito
 * fiscal en el cliente igual que el servidor (que lo vuelve a comprobar con su ficha).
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
  lines: InvoiceLineFormValues[]
}

/** Líneas de una factura o cotización. */
export const saleLinesField = (quantityDecimals: number) => z.array(z.object({
  productId: z.string().min(1, PRODUCT_REQUIRED),
  quantity: quantityField(quantityDecimals),
  unitPrice: moneyField(),
  // Vacío = sin descuento: el payload lo omite (el servidor lo toma como 0).
  discountPercent: z.string().trim().refine((v) => v === '' || isPercent(v), PERCENT_MESSAGE),
  itbis: z.string().refine(isItbisOption, ITBIS_MESSAGE),
}), { error: LINES_MIN }).min(1, LINES_MIN).max(MAX_LINES, LINES_MAX)

/**
 * Reglas del contrato, compartidas por el formulario y el mock. `quantityDecimals` viene de la configuración de la
 * empresa. Un borrador se valida igual que una factura emitida, salvo el medio de pago y la cuenta (`cashPaymentIssues`).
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
  lines: saleLinesField(quantityDecimals),
}).superRefine((v, ctx) => {
  const fail = (path: string, message: string) => ctx.addIssue({ code: 'custom', path: [path], message })
  if (v.paymentCondition === 'CREDIT') {
    if (v.dueDate === '') fail('dueDate', DUE_DATE_REQUIRED)
    else if (!isIsoDate(v.dueDate)) fail('dueDate', DATE_MESSAGE)
    else if (isIsoDate(v.issueDate) && v.dueDate < v.issueDate) fail('dueDate', DUE_BEFORE_ISSUE)
  } else if (v.dueDate !== '') fail('dueDate', DUE_NOT_ALLOWED)
  if (v.receiptType === 'REGIMEN_ESPECIAL') {
    v.lines.forEach((line, i) => {
      if (rateOf(line.itbis) !== '0.00') ctx.addIssue({ code: 'custom', path: ['lines', i, 'itbis'], message: SPECIAL_REGIME_RATE })
    })
  }
  if (v.receiptType !== 'CONSUMIDOR_FINAL' && v.customerId !== '' && v.customerTaxId.trim() === '') fail('receiptType', TAX_ID_REQUIRED)
  const hasNet = v.lines.some((line) => toCents(taxableOf(calculateLineAmounts({
    quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent || '0', itbisRate: '0',
  }))) > 0n)
  if (hasAddedTaxes(addedTaxesOf(v.taxes)) && !hasNet) ctx.addIssue({ code: 'custom', path: ['taxes', 'added'], message: TAXES_WITHOUT_NET })
})

export type InvoiceFormOutput = z.output<ReturnType<typeof invoiceSchema>>

/** Documento con un cliente o producto que ya no está activo: el servidor lo rechazaría al guardar. */
export const inactiveCustomerNote = (name: string) => `El cliente "${name}" ya no está activo: cámbialo antes de guardar.`
export const inactiveProductNote = (name: string) => `"${name}" ya no está activo en el catálogo: cámbialo antes de guardar.`

export const emptyInvoiceLine = (itbis: string): InvoiceLineFormValues => ({
  productId: '', quantity: '1', unitPrice: '0.00', discountPercent: '0', itbis,
})

export function invoiceFormDefaults({ issueDate, itbisRate }: { issueDate: string; itbisRate: string }): InvoiceFormValues {
  return {
    customerId: '', customerTaxId: '', receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CASH', issueDate, dueDate: '', notes: '',
    ...cashPaymentValues(),
    incomeType: 'OPERATIONS', taxes: addedTaxesFormValues(),
    lines: [emptyInvoiceLine(itbisRate)],
  }
}

const LINE_KEYS = ['productId', 'quantity', 'unitPrice', 'discountPercent', 'itbis'] as const

export const LINE_FORM_FIELDS = [
  'lines', ...Array.from({ length: MAX_LINES }, (_, i) => LINE_KEYS.map((key) => `lines.${i}.${key}`)).flat(),
]

/** Campos que pueden recibir un error del servidor; el resto va al aviso general. */
export const INVOICE_FORM_FIELDS = [
  'customerId', 'receiptType', 'paymentCondition', 'issueDate', 'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'incomeType',
  'taxes.selectiveTax', 'taxes.otherTaxes', 'taxes.legalTip', ...LINE_FORM_FIELDS,
] as Path<InvoiceFormValues>[]
