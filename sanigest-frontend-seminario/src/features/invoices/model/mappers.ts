import { addedTaxesFormValues, addedTaxesOf, hasAddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { cashPaymentValues, toCashPayment } from '@/features/shared-ledger/model/cashPayment'
import { taxOptionOf, type ProductDetail } from '@/features/products/model/types'
import { percentText, quantityText } from '@/shared/forms/decimalFields'
import { addDays, trimPercent } from '@/shared/lib/businessDate'
import { calculateLineAmounts, sumAmounts, type Amounts } from '@/shared/lib/decimal'
import { emptyInvoiceLine, EXEMPT, rateOf, type InvoiceFormOutput, type InvoiceFormValues, type InvoiceLineFormValues } from './schemas'
import type { CreateInvoiceRequest, InvoiceDetail, InvoiceLine, InvoiceLineInput, InvoiceStatus } from './types'

/** Already validated form → body of the `POST`/`PUT`. It never carries `ncf`; it does not send what is empty or what does not apply. */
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
    ...(values.warehouseId ? { warehouseId: values.warehouseId } : {}),
    lines: values.lines.map(toLineInput),
  }
}

/** Form line of an invoice or quote → body line. */
export const toLineInput = (line: InvoiceLineFormValues): InvoiceLineInput => ({
  productId: line.productId,
  quantity: quantityText(line.quantity),
  unitPrice: line.unitPrice,
  ...(line.discountPercent.trim() ? { discountPercent: percentText(line.discountPercent) } : {}),
  itbisRate: percentText(rateOf(line.itbis)),
  ...(line.itbis === EXEMPT ? { itbisExempt: true as const } : {}),
  ...(line.lot ? { lot: line.lot } : {}),
  ...(line.serials?.length ? { serials: line.serials } : {}),
})

/** Stored line → form values. */
export const toLineFormValues = (line: InvoiceLine): InvoiceLineFormValues => ({
  productId: line.productId, quantity: line.quantity, unitPrice: line.unitPrice,
  discountPercent: trimPercent(line.discountPercent), itbis: line.itbisExempt ? EXEMPT : line.itbisRate,
  ...(line.lot ? { lot: line.lot } : {}),
  ...(line.serials.length > 0 ? { serials: line.serials } : {}),
})

/** Stored draft → form values. */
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
    warehouseId: detail.warehouseId ?? '',
    lines: detail.lines.length === 0 ? [emptyInvoiceLine(itbisRate)] : detail.lines.map(toLineFormValues),
  }
}

/** Preview of a form line, with the same rule as the server. */
export const previewLine = (line: InvoiceLineFormValues): Amounts =>
  calculateLineAmounts({
    quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent.trim() || '0', itbisRate: rateOf(line.itbis),
  })

export const previewTotals = (lines: readonly InvoiceLineFormValues[]) => sumAmounts(lines.map(previewLine))

/**
 * Due date proposed when choosing credit: the issue date plus `defaultCreditTermDays` from the company settings.
 * Customers do not have their own term yet (`creditTermDays`, pending in customer-service).
 */
export const proposeDueDate = (issueDate: string, defaultTermDays: number) => addDays(issueDate, defaultTermDays)

/** ITBIS of the catalog item → dropdown option. */
export const itbisOfProduct = (product: Partial<Pick<ProductDetail, 'taxRate' | 'taxExempt'>>, fallback: string): string =>
  (product.taxRate ? taxOptionOf({ taxRate: product.taxRate, taxExempt: product.taxExempt === true }) : fallback)
