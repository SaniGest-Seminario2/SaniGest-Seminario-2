import { rateOf, saleLinesField } from '@/features/invoices/model/schemas'
import { itbisOfProduct, toLineInput } from '@/features/invoices/model/mappers'
import { insufficientStock, linesOverStock } from '@/features/invoices/model/stock'
import type { InvoiceLineInput } from '@/features/invoices/model/types'
import type { ProductDetail } from '@/features/products/model/types'
import { calculateLineAmounts, fromCents, sumAmounts, toCents, type Amounts } from '@/shared/lib/decimal'
import { addQuantities, normalizeQuantity } from '@/shared/lib/quantity'

export type SaleProduct = Pick<ProductDetail, 'id' | 'name' | 'sku' | 'type' | 'price' | 'finalPrice' | 'taxRate' | 'taxExempt' | 'currentStock'>
/** `serverError`: lo que rechazó el servidor en esta línea; se quita al cambiarla. */
export type CartLine = { product: SaleProduct; quantity: string; serverError?: string }

/** Pasar otra vez el mismo artículo suma uno. Los datos nuevos del catálogo reemplazan a los anteriores. */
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

/** Problema de cada línea, en su orden; `null` si se puede vender. Las mismas reglas que la factura. */
export function lineProblems(cart: readonly CartLine[], quantityDecimals: number): (string | null)[] {
  const schema = saleLinesField(quantityDecimals)
  const stocks = Object.fromEntries(cart.map(({ product }) => [product.id, product.type === 'PRODUCT' ? product.currentStock : null]))
  const over = new Map(linesOverStock(cart.map(toFormLine), stocks).map((o) => [o.index, o.available]))
  return cart.map((line, index) => {
    const invalid = schema.safeParse([toFormLine(line)]).error?.issues[0]?.message
    const available = over.get(index)
    return invalid ?? (available === undefined ? line.serverError ?? null : insufficientStock(available))
  })
}

/** Cambio que se devuelve; `null` si lo recibido no alcanza. Sin escribir lo recibido, es el importe exacto. */
export function changeOf(received: string, total: string): string | null {
  if (received === '') return '0.00'
  const cents = toCents(received) - toCents(total)
  return cents < 0n ? null : fromCents(cents)
}
