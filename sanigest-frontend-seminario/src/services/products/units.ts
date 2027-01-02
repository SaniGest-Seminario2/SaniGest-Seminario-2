import { translator, type DocumentTranslator } from '@/shared/i18n'
import { fromCents } from '@/shared/lib/decimal'
import { formatQuantity, normalizeQuantity, quantityScale, quantityUnits } from '@/shared/lib/quantity'
import type { ProductUnit, UnitConversion } from '@/types/products'

const doc = translator('documents')

/**
 * Other units of a product: a box of 12. Its stock, its cost and its prices are those of its own unit; a document has the quantity and
 * the price of the unit it says, and the factor: how many of the product's own unit it holds. The rules are the server's `UnitQuantity`.
 */

/** Of a line in the product's own unit. */
export const OWN_UNIT_FACTOR = '1'
/** What the server stores of a quantity. */
const QUANTITY_DECIMALS = 4
/** Enough to get back the same price of the other unit. */
const OWN_PRICE_DECIMALS = 10

/** `unit` and `unitFactor` of a line; without them it is in the product's own unit. */
export type InUnit = { unit?: string | null; unitFactor?: string }

type Rounding = 'HALF_UP' | 'FLOOR'

/** Decimal text × or ÷ another, as an integer in units of 10^-decimals. */
function scaled(left: string, operation: 'times' | 'over', right: string, decimals: number, rounding: Rounding = 'HALF_UP'): bigint {
  const [first, second] = [quantityScale(left), quantityScale(right)]
  const shift = 10n ** BigInt(decimals)
  const [dividend, divisor] = operation === 'times'
    ? [quantityUnits(left, first) * quantityUnits(right, second) * shift, 10n ** BigInt(first + second)]
    : [quantityUnits(left, first) * 10n ** BigInt(second) * shift, quantityUnits(right, second) * 10n ** BigInt(first)]
  if (divisor === 0n) return 0n
  return rounding === 'FLOOR' ? dividend / divisor : (dividend * 2n + divisor) / (divisor * 2n)
}

function decimalText(value: bigint, decimals: number): string {
  const digits = value.toString().padStart(decimals + 1, '0')
  return normalizeQuantity(`${digits.slice(0, -decimals)}.${digits.slice(-decimals)}`) ?? '0'
}

/** A quantity of the unit in the product's own one. One of a box of 12 is written 0.0833 boxes: it is 1, not 0.9996. */
export function toOwnUnit(quantity: string, factor: string): string {
  const exact = decimalText(scaled(quantity, 'times', factor, QUANTITY_DECIMALS), QUANTITY_DECIMALS)
  if (quantityScale(quantity) < QUANTITY_DECIMALS) return exact
  const whole = scaled(quantity, 'times', factor, 0).toString()
  return whole !== '0' && fromOwnUnit(whole, factor, 'HALF_UP') === quantity ? whole : exact
}

/** How much of the unit there is in a quantity of the product's own one: with `FLOOR`, never more than what there is. */
export const fromOwnUnit = (quantity: string, factor: string, rounding: Rounding = 'FLOOR'): string =>
  decimalText(scaled(quantity, 'over', factor, QUANTITY_DECIMALS, rounding), QUANTITY_DECIMALS)

/** What a line moves of the stock; `null` if its quantity is not valid yet. */
export function ownUnitQuantity({ quantity, unitFactor = OWN_UNIT_FACTOR }: InUnit & { quantity: string }): string | null {
  const normalized = normalizeQuantity(quantity)
  return normalized === null ? null : toOwnUnit(normalized, unitFactor)
}

/** Price or cost of the unit, from the one of the product's own. */
export const priceOfUnit = (ownPrice: string, factor: string = OWN_UNIT_FACTOR): string => fromCents(scaled(ownPrice, 'times', factor, 2))

/** The opposite of {@link priceOfUnit}. */
export const ownUnitPrice = (price: string, factor: string = OWN_UNIT_FACTOR): string =>
  (factor === OWN_UNIT_FACTOR ? price : decimalText(scaled(price, 'over', factor, OWN_PRICE_DECIMALS), OWN_PRICE_DECIMALS))

/** Factor of a unit in the catalog now. The one that is no longer there keeps what the document stored. */
export const factorOf = (units: readonly UnitConversion[], { unit, unitFactor = OWN_UNIT_FACTOR }: InUnit): string =>
  units.find((other) => other.unit === unit)?.factor ?? unitFactor

/** The unit a barcode belongs to; `undefined` if it is the product's own. */
export const unitOfBarcode = (units: readonly UnitConversion[], code: string): UnitConversion | undefined =>
  units.find((other) => other.barcode !== null && other.barcode.toLowerCase() === code.trim().toLowerCase())

/** `"Caja de 12"` in the language of a document; the name alone if it is the product's own unit. */
export const unitText = (translate: DocumentTranslator, unit: ProductUnit, factor: string = OWN_UNIT_FACTOR): string => (factor === OWN_UNIT_FACTOR
  ? translate(`unit_${unit}`) : translate('unitHolding', { unit: translate(`unit_${unit}`), factor: formatQuantity(factor) }))
/** The same, in the language of the screen. */
export const unitLabel = (unit: ProductUnit, factor?: string): string => unitText(doc, unit, factor)
