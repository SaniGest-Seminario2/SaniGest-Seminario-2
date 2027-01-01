import { translator } from '@/shared/i18n'
import { addQuantities, compareQuantities, formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'

const t = translator('invoices')

/**
 * Stock of the products in the lines: `null` if the item does not track it (services or products without
 * inventory), and then it is not limited. Absent = not known yet.
 */
export type StockByProduct = Readonly<Record<string, string | null>>

/** Same text as Billing Service (`InvoiceFacade.INSUFFICIENT_STOCK`). */
export const insufficientStock = (available: string) => t('insufficientStock', { available: formatQuantity(available) })
export const availableHint = (available: string) => t('available', { available: formatQuantity(available) })

/** Sum of what was requested per product, with all its lines. Invalid quantities do not count (the schema marks them). */
export function requestedByProduct(lines: readonly { productId: string; quantity: string }[]): Map<string, string> {
  const result = new Map<string, string>()
  for (const line of lines) {
    const quantity = normalizeQuantity(line.quantity ?? '')
    if (!line.productId || quantity === null) continue
    result.set(line.productId, addQuantities(result.get(line.productId) ?? '0', quantity))
  }
  return result
}

/**
 * Indexes of the lines whose product is not enough to issue, with the available stock. As on the server, each line of
 * the product is marked. A product whose stock is not known yet is not marked: the server decides.
 *
 * @param allowNegative the company sells what it does not have: nothing is marked
 */
export function linesOverStock(
  lines: readonly { productId: string; quantity: string }[], stocks: StockByProduct, allowNegative = false,
) {
  const over: { index: number; available: string }[] = []
  if (allowNegative) return over
  const requested = requestedByProduct(lines)
  lines.forEach((line, index) => {
    const available = stocks[line.productId]
    const total = requested.get(line.productId)
    if (available == null || total === undefined) return
    // What is owed (negative stock) is not available: there is none.
    const left = normalizeQuantity(available) ?? '0'
    if (compareQuantities(total, left) > 0) over.push({ index, available: left })
  })
  return over
}
