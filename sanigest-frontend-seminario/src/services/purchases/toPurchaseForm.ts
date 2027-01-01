import { subtractMoney } from '@/shared/lib/decimal'
import { trimPercent } from '@/shared/lib/businessDate'
import { CONCEPT_MAX, DESCRIPTION_MAX, MAX_LINES, purchaseFormDefaults, type PurchaseFormValues } from '@/schemas/purchases'
import { NO_TAXES, taxesFormValues } from './purchaseTaxes'
import type { PurchaseType } from '@/types/documents'
import type { ReceivedInvoice } from '@/types/receivedInvoices'

/**
 * Received invoice → form values. In a purchase each line's product is still to be chosen: the description is the
 * supplier's. In an expense the lines are summed up in one amount; with different ITBIS rates, the user adjusts it.
 */
export function receivedToForm(invoice: ReceivedInvoice, type: PurchaseType, itbisRate: string): PurchaseFormValues {
  const defaults = purchaseFormDefaults({ documentDate: invoice.issueDate, itbisRate, type })
  const rates = new Set(invoice.lines.map((line) => line.itbisRate))
  return {
    ...defaults,
    supplierId: invoice.supplierId ?? '',
    ncf: invoice.ncf,
    paymentCondition: invoice.paymentCondition,
    dueDate: invoice.dueDate ?? '',
    taxes: taxesFormValues({ ...NO_TAXES, ...invoice.taxes }, invoice.itbis),
    lines: invoice.lines.slice(0, MAX_LINES).map((line) => ({
      productId: '', description: line.description.slice(0, DESCRIPTION_MAX), quantity: line.quantity, unitCost: line.unitPrice,
      discountPercent: trimPercent(line.discountPercent), itbisRate: line.itbisRate,
    })),
    expense: {
      ...defaults.expense,
      concept: invoice.lines.map((line) => line.description).join(', ').slice(0, CONCEPT_MAX),
      amount: subtractMoney(invoice.subtotal, invoice.discount),
      itbisRate: rates.size === 1 ? [...rates][0] : itbisRate,
    },
  }
}
