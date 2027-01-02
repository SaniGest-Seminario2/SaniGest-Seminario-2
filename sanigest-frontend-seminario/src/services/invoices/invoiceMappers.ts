import { addedTaxesFormValues, addedTaxesOf, hasAddedTaxes } from '@/services/shared-ledger/addedTaxes'
import { cashPaymentValues, toCashPayment } from '@/services/shared-ledger/cashPayment'
import { ownUnitPrice } from '@/services/products/units'
import { taxOptionOf, type ProductDetail, type ProductUnit } from '@/types/products'
import { percentText, quantityText } from '@/shared/forms/decimalFields'
import { addDays, trimPercent } from '@/shared/lib/businessDate'
import { calculateLineAmounts, sumAmounts, type LineAmounts } from '@/shared/lib/decimal'
import { emptyInvoiceLine, EXEMPT, rateOf, type InvoiceFormOutput, type InvoiceFormValues, type InvoiceLineFormValues } from '@/schemas/invoices'
import type { CreateInvoiceRequest, InvoiceDetail, InvoiceLine, InvoiceLineInput, InvoiceStatus } from '@/types/invoices'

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
  ...(line.unit ? { unit: line.unit as ProductUnit } : {}),
  quantity: quantityText(line.quantity),
  unitPrice: line.unitPrice,
  ...(line.manualPrice ? { manualPrice: true as const } : {}),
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
  ...(line.unit ? { unit: line.unit, unitFactor: line.unitFactor } : {}),
  ...(line.originalPrice ? { manualPrice: true } : {}),
  ...(line.lot ? { lot: line.lot } : {}),
  ...(line.serials.length > 0 ? { serials: line.serials } : {}),
})

/** Price of the own unit that each product of a document had from the lists or the catalog, also if another one was set by hand: what its drafts keep. */
export const agreedPrices = (lines: readonly Pick<InvoiceLine, 'productId' | 'unitPrice' | 'originalPrice' | 'unitFactor'>[]): Record<string, string> =>
  Object.fromEntries(lines.map((line) => [line.productId, ownUnitPrice(line.originalPrice ?? line.unitPrice, line.unitFactor)]))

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
export const previewLine = (line: InvoiceLineFormValues): LineAmounts =>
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
