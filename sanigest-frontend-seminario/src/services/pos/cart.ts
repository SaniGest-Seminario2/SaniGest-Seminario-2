import { quantityWith, serialsProblem } from '@/services/inventory/serials'
import { rateOf, saleLinesField } from '@/schemas/invoices'
import { itbisOfProduct, toLineInput } from '@/services/invoices/invoiceMappers'
import { insufficientStock, linesOverStock, type StockByProduct } from '@/services/invoices/stockAvailability'
import type { InvoiceLineInput } from '@/types/invoices'
import type { ProductDetail } from '@/types/products'
import { calculateLineAmounts, fromCents, sumAmounts, toCents, type LineAmounts } from '@/shared/lib/decimal'
import { addQuantities, normalizeQuantity } from '@/shared/lib/quantity'

export type SaleProduct = Pick<ProductDetail, 'id' | 'name' | 'sku' | 'type' | 'cost' | 'price' | 'finalPrice' | 'taxRate' | 'taxExempt' | 'currentStock' | 'tracking'>
/** `serverError`: what the server rejected on this line; it is removed when the line changes. */
export type CartLine = { product: SaleProduct; quantity: string; serials?: readonly string[]; serverError?: string }

/**
 * Scanning the same item again adds one. The catalog's new data replaces the previous data. With `serial`, what was scanned was that
 * unit: it is not added twice.
 */
export function addToCart(cart: readonly CartLine[], product: SaleProduct, serial?: string): CartLine[] {
  if (!cart.some((cartLine) => cartLine.product.id === product.id)) return [...cart, { product, quantity: '1', ...(serial && { serials: [serial] }) }]
  return cart.map((cartLine) => {
    if (cartLine.product.id !== product.id) return cartLine
    if (serial) return cartLine.serials?.includes(serial) ? cartLine : withSerials({ ...cartLine, product }, [...(cartLine.serials ?? []), serial])
    return { product, quantity: addQuantities(normalizeQuantity(cartLine.quantity) ?? '0', '1'), ...(cartLine.serials && { serials: cartLine.serials }) }
  })
}

/** With the price of the customer's list instead of the catalog's in the items that have one. */
export const withListPrices = (cart: readonly CartLine[], prices: Readonly<Record<string, { unitPrice: string }>>): CartLine[] => cart.map((line) => {
  const unitPrice = prices[line.product.id]?.unitPrice
  if (unitPrice === undefined) return line
  const itbisRate = rateOf(itbisOfProduct(line.product, '0.00'))
  const finalPrice = calculateLineAmounts({ quantity: '1', unitPrice, discountPercent: '0', itbisRate }).total
  return { ...line, product: { ...line.product, price: unitPrice, finalPrice } }
})

/** The quantity goes with the serial numbers. */
export const withSerials = ({ product, quantity, serials = [] }: CartLine, next: readonly string[]): CartLine =>
  ({ product, quantity: quantityWith(quantity, serials, next), serials: next })

const toFormLine = ({ product, quantity, serials }: CartLine) => ({
  productId: product.id, quantity, unitPrice: product.price, discountPercent: '', itbis: itbisOfProduct(product, '0.00'),
  ...(serials?.length && { serials: [...serials] }),
})

export const lineAmounts = (line: CartLine): LineAmounts => {
  const form = toFormLine(line)
  return calculateLineAmounts({ quantity: normalizeQuantity(line.quantity) ?? '0', unitPrice: form.unitPrice, discountPercent: '0', itbisRate: rateOf(form.itbis) })
}
export const cartTotals = (cart: readonly CartLine[]) => sumAmounts(cart.map(lineAmounts))
export const toLines = (cart: readonly CartLine[]): InvoiceLineInput[] => cart.map((cartLine) => toLineInput(toFormLine(cartLine)))

/**
 * Problem of each line, in order; `null` if it can be sold. The same rules as the invoice.
 *
 * @param stocks those of the warehouse it is sold from, once known; without them, the total
 */
export function lineProblems(cart: readonly CartLine[], quantityDecimals: number, allowNegativeStock = false, inWarehouse: StockByProduct = {}): (string | null)[] {
  const schema = saleLinesField(quantityDecimals)
  const stocks = Object.fromEntries(cart.map(({ product }) => [product.id, product.type === 'PRODUCT' ? inWarehouse[product.id] ?? product.currentStock : null]))
  const over = new Map(linesOverStock(cart.map(toFormLine), stocks, allowNegativeStock).map((option) => [option.index, option.available]))
  return cart.map((line, index) => {
    const invalid = schema.safeParse([toFormLine(line)]).error?.issues[0]?.message
    const available = over.get(index)
    const serials = line.product.tracking === 'SERIAL' ? serialsProblem(line.serials ?? [], line.quantity) : null
    return invalid ?? (available === undefined ? serials ?? line.serverError ?? null : insufficientStock(available))
  })
}

/** Change to give back; `null` if what was received is not enough. Without typing what was received, it is the exact amount. */
export function changeOf(received: string, total: string): string | null {
  if (received === '') return '0.00'
  const cents = toCents(received) - toCents(total)
  return cents < 0n ? null : fromCents(cents)
}
