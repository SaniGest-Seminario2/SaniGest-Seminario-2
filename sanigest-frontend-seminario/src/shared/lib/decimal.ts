/**
 * Amounts of business documents (purchases, invoices) with exact decimal arithmetic (`BigInt`), never with `number`.
 * It is the rule of the contracts (`PurchaseCalculator` in purchasing-service; the same one proposed for invoices),
 * which the server applies: in the forms it is only a preview. Each line amount is rounded to 2 decimals HALF_UP
 * before being added:
 *
 *   subtotal = round2(quantity × unit price)
 *   discount = round2(subtotal × discount% / 100)
 *   itbis = round2((subtotal − discount) × rate / 100)
 *   total = subtotal − discount + itbis
 *
 * and the document's totals are the sums of those already rounded amounts.
 */

/** Money: string with 2 decimals. */
export type LineAmounts = { subtotal: string; discount: string; itbis: string; total: string }

type Decimal = { units: bigint; scale: number }

const DECIMAL = /^(\d+)(?:\.(\d+))?$/

/** `"12.50"` → 1250 at scale 2. An invalid or empty text counts as 0: the validation belongs to the schema. */
function parseDecimal(value: string): Decimal {
  const match = DECIMAL.exec(value.trim())
  if (!match) return { units: 0n, scale: 0 }
  const fraction = match[2] ?? ''
  return { units: BigInt(match[1] + fraction), scale: fraction.length }
}

const powerOfTen = (count: number) => 10n ** BigInt(count)

/** Division with HALF_UP rounding (half moves away from zero, like `RoundingMode.HALF_UP`). `divisor` > 0. */
export function divideHalfUp(dividend: bigint, divisor: bigint): bigint {
  const magnitude = dividend < 0n ? -dividend : dividend
  const rounded = (magnitude * 2n + divisor) / (divisor * 2n)
  return dividend < 0n ? -rounded : rounded
}

/** Amount → cents, rounding HALF_UP if it carries more than 2 decimals. */
export function toCents(amount: string): bigint {
  const { units, scale } = parseDecimal(amount)
  return scale <= 2 ? units * powerOfTen(2 - scale) : divideHalfUp(units, powerOfTen(scale - 2))
}

/** Like {@link toCents}, for amounts that can be negative (a balance, a loss). Inverse of {@link fromCents}. */
export const signedCents = (amount: string): bigint => (amount.startsWith('-') ? -toCents(amount.slice(1)) : toCents(amount))

/** Cents → `"-1234.50"`. */
export function fromCents(cents: bigint): string {
  const digits = (cents < 0n ? -cents : cents).toString().padStart(3, '0')
  return `${cents < 0n ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`
}

/** `cents × percentage / 100`, rounded to cents. */
export function percentOf(cents: bigint, percent: string): bigint {
  const parsedPercent = parseDecimal(percent)
  return divideHalfUp(cents * parsedPercent.units, 100n * powerOfTen(parsedPercent.scale))
}

export const amountsOf = (subtotal: bigint, discount: bigint, itbis: bigint): LineAmounts => ({
  subtotal: fromCents(subtotal), discount: fromCents(discount), itbis: fromCents(itbis),
  total: fromCents(subtotal - discount + itbis),
})

export type LineAmountsInput = { quantity: string; unitPrice: string; discountPercent: string; itbisRate: string }

/** Amounts of a line: `unitPrice` is the cost in a purchase and the sale price in an invoice. */
export function calculateLineAmounts({ quantity, unitPrice, discountPercent, itbisRate }: LineAmountsInput): LineAmounts {
  const decimal = parseDecimal(quantity)
  const subtotal = divideHalfUp(decimal.units * toCents(unitPrice), powerOfTen(decimal.scale))
  const discount = percentOf(subtotal, discountPercent)
  return amountsOf(subtotal, discount, percentOf(subtotal - discount, itbisRate))
}

/** Adds already rounded amounts. Without lines, everything is 0. */
export function sumAmounts(list: readonly LineAmounts[]): LineAmounts {
  let subtotal = 0n
  let discount = 0n
  let itbis = 0n
  for (const amounts of list) {
    subtotal += toCents(amounts.subtotal)
    discount += toCents(amounts.discount)
    itbis += toCents(amounts.itbis)
  }
  return amountsOf(subtotal, discount, itbis)
}

/** Sum of amounts (`"1.10"` + `"2.205"` → each one rounded). */
export const addMoney = (...amounts: readonly string[]) => fromCents(amounts.reduce((sum, amount) => sum + toCents(amount), 0n))
export const subtractMoney = (left: string, right: string) => fromCents(toCents(left) - toCents(right))
/** Half, HALF_UP (the balance of the sample data with a partial payment). */
export const halfOf = (amount: string) => fromCents(divideHalfUp(toCents(amount), 2n))
/** Taxable base of a line: subtotal − discount. */
export const taxableOf = (amounts: LineAmounts) => subtractMoney(amounts.subtotal, amounts.discount)
