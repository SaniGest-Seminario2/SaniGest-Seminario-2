import { normalizeMoney } from '@/shared/lib/money'
import { quantityScale, quantityUnits } from '@/shared/lib/quantity'

/**
 * Price calculations in cents with `BigInt` and HALF_UP rounding, like the server. In the form they are preliminary:
 * the record shows the values the API returns.
 */

/** Division with HALF_UP rounding (half moves away from zero, like `RoundingMode.HALF_UP`). `divisor` > 0. */
function divideHalfUp(dividend: bigint, divisor: bigint): bigint {
  const magnitude = dividend < 0n ? -dividend : dividend
  const rounded = (magnitude * 2n + divisor) / (divisor * 2n)
  return dividend < 0n ? -rounded : rounded
}

/** Amount (`"1234.5"`, `""` = 0) → cents. An invalid text counts as 0: the validation belongs to the schema. */
const toCents = (amount: string) => BigInt((normalizeMoney(amount) ?? '0.00').replace('.', ''))

/** Hundredths → `"-1234.50"`. */
function fromCents(cents: bigint): string {
  const digits = (cents < 0n ? -cents : cents).toString().padStart(3, '0')
  return `${cents < 0n ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`
}

export type ProductPricing = { finalPrice: string; grossProfit: string; grossMargin: string | null }

/** `taxRate` in %, with 2 decimals (`"18.00"`). The margin is `null` if the price is 0. */
export function calculatePricing({ cost, price, taxRate }: { cost: string; price: string; taxRate: string }): ProductPricing {
  const priceCents = toCents(price)
  const profit = priceCents - toCents(cost)
  return {
    finalPrice: fromCents(divideHalfUp(priceCents * (10_000n + toCents(taxRate)), 10_000n)),
    grossProfit: fromCents(profit),
    grossMargin: priceCents === 0n ? null : fromCents(divideHalfUp(profit * 10_000n, priceCents)),
  }
}

/** Value of the stock at cost. `quantity` already normalized. */
export function calculateStockValue(quantity: string, cost: string): string {
  const scale = quantityScale(quantity)
  return fromCents(divideHalfUp(quantityUnits(quantity, scale) * toCents(cost), 10n ** BigInt(scale)))
}

export const isBelowCost = (price: string, cost: string) => toCents(price) < toCents(cost)

/** `"27.45"` → `"27.45%"`; without a margin, "—". */
export const formatMargin = (margin: string | null) => (margin === null ? '—' : `${margin}%`)
