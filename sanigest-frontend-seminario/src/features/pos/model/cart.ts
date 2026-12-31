import { rateOf, saleLinesField } from '@/features/invoices/model/schemas'
import { itbisOfProduct, toLineInput } from '@/features/invoices/model/mappers'
import { insufficientStock, linesOverStock, type StockByProduct } from '@/features/invoices/model/stock'
import type { InvoiceLineInput } from '@/features/invoices/model/types'
import type { ProductDetail } from '@/features/products/model/types'
import { calculateLineAmounts, fromCents, sumAmounts, toCents, type Amounts } from '@/shared/lib/decimal'
import { addQuantities, normalizeQuantity } from '@/shared/lib/quantity'

export type SaleProduct = Pick<ProductDetail, 'id' | 'name' | 'sku' | 'type' | 'price' | 'finalPrice' | 'taxRate' | 'taxExempt' | 'currentStock'>
/** `serverError`: what the server rejected on this line; it is removed when the line changes. */
export type CartLine = { product: SaleProduct; quantity: string; serverError?: string }

/** Scanning the same item again adds one. The catalog's new data replaces the previous data. */
export function addToCart(cart: readonly CartLine[], product: SaleProduct): CartLine[] {
  if (!cart.some((l) => l.product.id === product.id)) return [...cart, { product, quantity: '1' }]
  return cart.map((l) => (l.product.id === product.id ? { product, quantity: addQuantities(normalizeQuantity(l.quantity) ?? '0', '1') } : l))
}

const toFormLine = ({ product, quantity }: CartLine) => ({
  productId: product.id, quantity, unitPrice: product.price, discountPercent: '', itbis: itbisOfProduct(product, '0.00'),
})

export const lineAmounts = (line: CartLine): Amounts => {
  const form = toFormLine(line)
  return calculateLineAmounts({ quantity: normalizeQuantity(line.quantity) ?? '0', unitPrice: form.unitPrice, discountPercent: '0', itbisRate: rateOf(form.itbis) })
}
export const cartTotals = (cart: readonly CartLine[]) => sumAmounts(cart.map(lineAmounts))
export const toLines = (cart: readonly CartLine[]): InvoiceLineInput[] => cart.map((l) => toLineInput(toFormLine(l)))

/**
 * Problem of each line, in order; `null` if it can be sold. The same rules as the invoice.
 *
 * @param stocks those of the warehouse it is sold from, once known; without them, the total
 */
export function lineProblems(cart: readonly CartLine[], quantityDecimals: number, allowNegativeStock = false, inWarehouse: StockByProduct = {}): (string | null)[] {
  const schema = saleLinesField(quantityDecimals)
  const stocks = Object.fromEntries(cart.map(({ product }) => [product.id, product.type === 'PRODUCT' ? inWarehouse[product.id] ?? product.currentStock : null]))
  const over = new Map(linesOverStock(cart.map(toFormLine), stocks, allowNegativeStock).map((o) => [o.index, o.available]))
  return cart.map((line, index) => {
    const invalid = schema.safeParse([toFormLine(line)]).error?.issues[0]?.message
    const available = over.get(index)
    return invalid ?? (available === undefined ? line.serverError ?? null : insufficientStock(available))
  })
}

/** Change to give back; `null` if what was received is not enough. Without typing what was received, it is the exact amount. */
export function changeOf(received: string, total: string): string | null {
  if (received === '') return '0.00'
  const cents = toCents(received) - toCents(total)
  return cents < 0n ? null : fromCents(cents)
}
