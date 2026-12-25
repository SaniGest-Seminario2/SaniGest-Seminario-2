import { normalizeMoney } from '@/shared/lib/money'
import { quantityScale, quantityUnits } from '@/shared/lib/quantity'

/**
 * Cálculos de precio en centavos con `BigInt` y redondeo HALF_UP, como el servidor. En el formulario son preliminares:
 * la ficha muestra los valores que devuelve la API.
 */

/** División con redondeo HALF_UP (la mitad se aleja de cero, como `RoundingMode.HALF_UP`). `divisor` > 0. */
function divideHalfUp(dividend: bigint, divisor: bigint): bigint {
  const magnitude = dividend < 0n ? -dividend : dividend
  const rounded = (magnitude * 2n + divisor) / (divisor * 2n)
  return dividend < 0n ? -rounded : rounded
}

/** Monto (`"1234.5"`, `""` = 0) → centavos. Un texto inválido cuenta como 0: la validación es del esquema. */
const toCents = (amount: string) => BigInt((normalizeMoney(amount) ?? '0.00').replace('.', ''))

/** Centésimas → `"-1234.50"`. */
function fromCents(cents: bigint): string {
  const digits = (cents < 0n ? -cents : cents).toString().padStart(3, '0')
  return `${cents < 0n ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`
}

export type Pricing = { finalPrice: string; grossProfit: string; grossMargin: string | null }

/** `taxRate` en %, con 2 decimales (`"18.00"`). El margen es `null` si el precio es 0. */
export function calculatePricing({ cost, price, taxRate }: { cost: string; price: string; taxRate: string }): Pricing {
  const priceCents = toCents(price)
  const profit = priceCents - toCents(cost)
  return {
    finalPrice: fromCents(divideHalfUp(priceCents * (10_000n + toCents(taxRate)), 10_000n)),
    grossProfit: fromCents(profit),
    grossMargin: priceCents === 0n ? null : fromCents(divideHalfUp(profit * 10_000n, priceCents)),
  }
}

/** Valor de las existencias al costo. `quantity` ya normalizada. */
export function calculateStockValue(quantity: string, cost: string): string {
  const scale = quantityScale(quantity)
  return fromCents(divideHalfUp(quantityUnits(quantity, scale) * toCents(cost), 10n ** BigInt(scale)))
}

export const isBelowCost = (price: string, cost: string) => toCents(price) < toCents(cost)

/** `"27.45"` → `"27.45%"`; sin margen, "—". */
export const formatMargin = (margin: string | null) => (margin === null ? '—' : `${margin}%`)
