import { quantityWith, serialsProblem } from '@/services/inventory/serials'
import { OWN_UNIT_FACTOR, ownUnitQuantity, priceOfUnit, type InUnit } from '@/services/products/units'
import { rateOf, saleLinesField } from '@/schemas/invoices'
import { itbisOfProduct, toLineInput } from '@/services/invoices/invoiceMappers'
import { insufficientStock, linesOverStock, type StockByProduct } from '@/services/invoices/stockAvailability'
import type { InvoiceLineInput } from '@/types/invoices'
import type { ProductDetail, ProductUnit, UnitConversion } from '@/types/products'
import { calculateLineAmounts, fromCents, sumAmounts, toCents, type LineAmounts } from '@/shared/lib/decimal'
import { addQuantities, normalizeQuantity } from '@/shared/lib/quantity'

export type SaleProduct = Pick<ProductDetail, 'id' | 'name' | 'sku' | 'type' | 'cost' | 'price' | 'finalPrice' | 'taxRate' | 'taxExempt' | 'currentStock' | 'tracking' | 'unit' | 'units'>
/**
 * `product`, with the price of the unit of the line in what {@link withPrices} returns. `serverError`: what the server rejected on this
 * line; it is removed when the line changes.
 */
export type CartLine = { product: SaleProduct; unit?: ProductUnit; unitFactor?: string; quantity: string; serials?: readonly string[]; serverError?: string }

/** A box and a unit of the same item are two lines. */
export const cartLineKey = ({ product, unit = product.unit }: Pick<CartLine, 'product' | 'unit'>) => `${product.id}:${unit}`

const inUnit = (conversion: UnitConversion | undefined): Pick<CartLine, 'unit' | 'unitFactor'> =>
  (conversion ? { unit: conversion.unit, unitFactor: conversion.factor } : {})

/**
 * Scanning the same item again, in the same unit, adds one. The catalog's new data replaces the previous data. With `serial`, what was scanned was that
 * unit: it is not added twice.
 */
export function addToCart(cart: readonly CartLine[], product: SaleProduct, serial?: string, conversion?: UnitConversion): CartLine[] {
  const unit = inUnit(conversion)
  const key = cartLineKey({ product, ...unit })
  if (!cart.some((cartLine) => cartLineKey(cartLine) === key)) return [...cart, { product, ...unit, quantity: '1', ...(serial && { serials: [serial] }) }]
  return cart.map((cartLine) => {
    if (cartLineKey(cartLine) !== key) return cartLine
    if (serial) return cartLine.serials?.includes(serial) ? cartLine : withSerials({ ...cartLine, product }, [...(cartLine.serials ?? []), serial])
    return { product, ...unit, quantity: addQuantities(normalizeQuantity(cartLine.quantity) ?? '0', '1'), ...(cartLine.serials && { serials: cartLine.serials }) }
  })
}

/** The line in another unit. If there was already one in it, they are joined. */
export function changeUnit(cart: readonly CartLine[], key: string, conversion: UnitConversion | undefined): CartLine[] {
  const changed = cart.find((line) => cartLineKey(line) === key)
  if (!changed) return [...cart]
  const next: CartLine = { product: changed.product, ...inUnit(conversion), quantity: changed.quantity, ...(changed.serials && { serials: changed.serials }) }
  const joined = cart.find((line) => line !== changed && cartLineKey(line) === cartLineKey(next))
  if (joined) {
    next.quantity = addQuantities(normalizeQuantity(joined.quantity) ?? '0', normalizeQuantity(changed.quantity) ?? '0')
    const serials = [...(joined.serials ?? []), ...(changed.serials ?? [])]
    if (serials.length > 0) next.serials = serials
  }
  return cart.flatMap((line) => (line === changed ? [next] : line === joined ? [] : [line]))
}

/** With the price of each line's unit: from the customer's list or, in the items that are not in it, from the catalog. */
export const withPrices = (cart: readonly CartLine[], prices: Readonly<Record<string, { unitPrice: string }>>): CartLine[] => cart.map((line) => {
  const listPrice = prices[line.product.id]?.unitPrice
  if (listPrice === undefined && line.unitFactor === undefined) return line
  const unitPrice = priceOfUnit(listPrice ?? line.product.price, line.unitFactor)
  const itbisRate = rateOf(itbisOfProduct(line.product, '0.00'))
  const finalPrice = calculateLineAmounts({ quantity: '1', unitPrice, discountPercent: '0', itbisRate }).total
  return { ...line, product: { ...line.product, price: unitPrice, finalPrice } }
})

/** The quantity goes with the serial numbers, except that of a box: they are its units. */
export const withSerials = ({ product, unit, unitFactor, quantity, serials = [] }: CartLine, next: readonly string[]): CartLine => ({
  product, ...(unit && { unit, unitFactor }), serials: next,
  quantity: (unitFactor ?? OWN_UNIT_FACTOR) === OWN_UNIT_FACTOR ? quantityWith(quantity, serials, next) : quantity,
})

const toFormLine = ({ product, unit, unitFactor, quantity, serials }: CartLine) => ({
  productId: product.id, ...(unit && { unit, unitFactor }), quantity, unitPrice: product.price, discountPercent: '', itbis: itbisOfProduct(product, '0.00'),
  ...(serials?.length && { serials: [...serials] }),
})

/** How many units with serial numbers the line takes. */
export const unitsOfLine = (line: InUnit & { quantity: string }) => ownUnitQuantity(line) ?? line.quantity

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
    const serials = line.product.tracking === 'SERIAL' ? serialsProblem(line.serials ?? [], unitsOfLine(line)) : null
    return invalid ?? (available === undefined ? serials ?? line.serverError ?? null : insufficientStock(available))
  })
}

/** Change to give back; `null` if what was received is not enough. Without typing what was received, it is the exact amount. */
export function changeOf(received: string, total: string): string | null {
  if (received === '') return '0.00'
  const cents = toCents(received) - toCents(total)
  return cents < 0n ? null : fromCents(cents)
}
