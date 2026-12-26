import { addedTaxesFormValues, addedTaxesOf, hasAddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { cashPaymentValues, toCashPayment } from '@/features/shared-ledger/model/cashPayment'
import { taxOptionOf, type ProductDetail } from '@/features/products/model/types'
import { percentText, quantityText } from '@/shared/forms/decimalFields'
import { addDays, trimPercent } from '@/shared/lib/businessDate'
import { calculateLineAmounts, sumAmounts, type Amounts } from '@/shared/lib/decimal'
import { emptyInvoiceLine, EXEMPT, rateOf, type InvoiceFormOutput, type InvoiceFormValues, type InvoiceLineFormValues } from './schemas'
import type { CreateInvoiceRequest, InvoiceDetail, InvoiceLine, InvoiceLineInput, InvoiceStatus } from './types'

/** Formulario ya validado → cuerpo del `POST`/`PUT`. Nunca lleva `ncf`; no envía lo vacío ni lo que no aplica. */
export function toInvoiceRequest(values: InvoiceFormOutput, status: InvoiceStatus): CreateInvoiceRequest {
  const taxes = addedTaxesOf(values.taxes)
  return {
    customerId: values.customerId,
    receiptType: values.receiptType,
    paymentCondition: values.paymentCondition,
    issueDate: values.issueDate,
    status,
    ...(values.paymentCondition === 'CREDIT' ? { dueDate: values.dueDate } : {}),
    ...toCashPayment(values),
    ...(values.notes ? { notes: values.notes } : {}),
    incomeType: values.incomeType,
    ...(hasAddedTaxes(taxes) ? { taxes } : {}),
    lines: values.lines.map(toLineInput),
  }
}

/** Línea del formulario de una factura o cotización → línea del cuerpo. */
export const toLineInput = (line: InvoiceLineFormValues): InvoiceLineInput => ({
  productId: line.productId,
  quantity: quantityText(line.quantity),
  unitPrice: line.unitPrice,
  ...(line.discountPercent.trim() ? { discountPercent: percentText(line.discountPercent) } : {}),
  itbisRate: percentText(rateOf(line.itbis)),
  ...(line.itbis === EXEMPT ? { itbisExempt: true as const } : {}),
})

/** Línea guardada → valores del formulario. */
export const toLineFormValues = (line: InvoiceLine): InvoiceLineFormValues => ({
  productId: line.productId, quantity: line.quantity, unitPrice: line.unitPrice,
  discountPercent: trimPercent(line.discountPercent), itbis: line.itbisExempt ? EXEMPT : line.itbisRate,
})

/** Borrador guardado → valores del formulario. */
export function toInvoiceFormValues(detail: InvoiceDetail, itbisRate: string): InvoiceFormValues {
  return {
    customerId: detail.customerId,
    customerTaxId: detail.customerTaxId ?? '',
    receiptType: detail.receiptType,
    paymentCondition: detail.paymentCondition,
    issueDate: detail.issueDate,
    dueDate: detail.dueDate ?? '',
    ...cashPaymentValues(detail),
    notes: detail.notes ?? '',
    incomeType: detail.incomeType,
    taxes: addedTaxesFormValues(detail.taxes),
    lines: detail.lines.length === 0 ? [emptyInvoiceLine(itbisRate)] : detail.lines.map(toLineFormValues),
  }
}

/** Vista previa de una línea del formulario, con la misma regla que el servidor. */
export const previewLine = (line: InvoiceLineFormValues): Amounts =>
  calculateLineAmounts({
    quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent.trim() || '0', itbisRate: rateOf(line.itbis),
  })

export const previewTotals = (lines: readonly InvoiceLineFormValues[]) => sumAmounts(lines.map(previewLine))

/**
 * Vencimiento propuesto al elegir crédito: la emisión más `defaultCreditTermDays` de la configuración de la empresa.
 * Los clientes aún no tienen plazo propio (`creditTermDays`, pendiente en customer-service).
 */
export const proposeDueDate = (issueDate: string, defaultTermDays: number) => addDays(issueDate, defaultTermDays)

/** ITBIS del artículo del catálogo → opción del desplegable. */
export const itbisOfProduct = (product: Partial<Pick<ProductDetail, 'taxRate' | 'taxExempt'>>, fallback: string): string =>
  (product.taxRate ? taxOptionOf({ taxRate: product.taxRate, taxExempt: product.taxExempt === true }) : fallback)
