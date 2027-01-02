import { cashPaymentValues, toCashPayment } from '@/services/shared-ledger/cashPayment'
import { toWithholding, withholdingDefaults } from '@/services/shared-ledger/withholding'
import { trimPercent } from '@/shared/lib/businessDate'
import { percentText, quantityText } from '@/shared/forms/decimalFields'
import { itbisOf, typeDefaults, type PurchaseFormOutput, type PurchaseFormValues } from '@/schemas/purchases'
import { natureOf } from './costType'
import { hasTaxes, taxesFormValues, taxesOf } from './purchaseTaxes'
import { netAmount } from './purchaseTotals'
import type { ProductUnit } from '@/types/products'
import type { CreatePurchaseRequest, PurchaseDetail, PurchaseStatus } from '@/types/purchases'

export { toApiPath } from '@/errors/fieldPaths'
export { addDays, formatBusinessDate, todayIso, trimPercent } from '@/shared/lib/businessDate'

/** Already validated form → body of the `POST`/`PUT`. What is empty or does not apply is not sent. */
export function toPurchaseRequest(values: PurchaseFormOutput, status: PurchaseStatus): CreatePurchaseRequest {
  // A draft does not store it and on credit it is withheld in each payment.
  const withholding = status === 'REGISTERED' && values.paymentCondition === 'CASH' ? toWithholding(values) : undefined
  const taxes = taxesOf(values.taxes, itbisOf(values))
  const common = {
    supplierId: values.supplierId,
    documentDate: values.documentDate,
    receiptType: values.receiptType,
    paymentCondition: values.paymentCondition,
    status,
    ...(values.supplierInvoiceNumber ? { supplierInvoiceNumber: values.supplierInvoiceNumber } : {}),
    ...(values.receiptType !== 'OTRO' && values.ncf ? { ncf: values.ncf } : {}),
    ...(values.paymentCondition === 'CREDIT' ? { dueDate: values.dueDate } : {}),
    ...toCashPayment(values),
    ...(withholding ? { withholding } : {}),
    ...(values.notes ? { notes: values.notes } : {}),
    costType: values.costType,
    ...(hasTaxes(taxes) ? { taxes } : {}),
  }
  const toLineAmounts = (line: { quantity: string; unitCost: string; discountPercent: string; itbisRate: string }) => ({
    quantity: quantityText(line.quantity), unitCost: line.unitCost,
    ...(line.discountPercent.trim() ? { discountPercent: percentText(line.discountPercent) } : {}), itbisRate: percentText(line.itbisRate),
  })
  const toServiceAmounts = (values: Exclude<PurchaseFormOutput, { type: 'PURCHASE' }>) =>
    ({ servicesAmount: values.nature === 'BOTH' ? values.servicesAmount : values.nature === 'SERVICES' ? netAmount(values) : '0.00' })
  switch (values.type) {
    case 'PURCHASE':
      return {
        ...common, type: 'PURCHASE', receptionStatus: values.receptionStatus,
        lines: values.lines.map((line) => ({ productId: line.productId, ...(line.unit ? { unit: line.unit as ProductUnit } : {}), ...toLineAmounts(line) })),
        ...(values.warehouse ? { warehouse: values.warehouse } : {}),
        ...(values.warehouseId ? { warehouseId: values.warehouseId } : {}),
      }
    case 'ASSET':
      return {
        ...common, type: 'ASSET', assetCategory: values.assetCategory, ...toServiceAmounts(values),
        lines: values.lines.map((line) => ({ description: line.description, ...toLineAmounts(line) })),
      }
    case 'EXPENSE':
      return { ...common, type: 'EXPENSE', expense: { ...values.expense, itbisRate: percentText(values.expense.itbisRate) }, ...toServiceAmounts(values) }
  }
}

/** Stored draft → form values. What does not apply to the type keeps its initial values. */
export function toPurchaseFormValues(detail: PurchaseDetail, itbisRate: string): PurchaseFormValues {
  const defaults = typeDefaults(itbisRate, detail.type)
  return {
    type: detail.type,
    supplierId: detail.supplierId,
    documentDate: detail.documentDate,
    supplierInvoiceNumber: detail.supplierInvoiceNumber ?? '',
    receiptType: detail.receiptType,
    ncf: detail.ncf ?? '',
    paymentCondition: detail.paymentCondition,
    dueDate: detail.dueDate ?? '',
    ...cashPaymentValues(detail),
    ...withholdingDefaults(),
    notes: detail.notes ?? '',
    lines: detail.lines.length === 0 ? defaults.lines : detail.lines.map((line) => ({
      productId: line.productId ?? '', description: line.description ?? '', quantity: line.quantity, unitCost: line.unitCost,
      discountPercent: trimPercent(line.discountPercent), itbisRate: line.itbisRate, ...(line.unit ? { unit: line.unit, unitFactor: line.unitFactor } : {}),
    })),
    // An old draft may have been saved as partial: now what is partial is noted in Recepciones.
    receptionStatus: detail.receptionStatus === 'COMPLETE' ? 'COMPLETE' : 'PENDING',
    warehouse: detail.warehouse ?? '',
    warehouseId: detail.warehouseId ?? '',
    assetCategory: detail.assetCategory ?? defaults.assetCategory,
    expense: detail.expense
      ? { category: detail.expense.category, concept: detail.expense.concept, amount: detail.expense.amount, itbisRate: detail.expense.itbisRate }
      : defaults.expense,
    costType: detail.costType,
    nature: natureOf(detail.type, detail.goodsAmount, detail.servicesAmount),
    servicesAmount: detail.servicesAmount,
    taxes: taxesFormValues(detail.taxes, detail.itbis),
  }
}
