import type { Amounts } from './types'

/**
 * Importes de una compra con aritmética decimal exacta (`BigInt`), nunca con `number`. Es la regla del contrato
 * (contract.md, "Cálculo de importes"), que aplicará el servidor; en el formulario es solo una vista previa, la ficha
 * muestra lo que devuelve la API. Cada importe de línea se redondea a 2 decimales HALF_UP antes de sumarse:
 *
 *   subtotal = round2(cantidad × costo unitario)
 *   descuento = round2(subtotal × descuento% / 100)
 *   itbis = round2((subtotal − descuento) × tasa / 100)
 *   total = subtotal − descuento + itbis
 *
 * y los totales del documento son las sumas de esos importes ya redondeados.
 */

type Decimal = { units: bigint; scale: number }

const DECIMAL = /^(\d+)(?:\.(\d+))?$/

/** `"12.50"` → 1250 en escala 2. Un texto inválido o vacío cuenta como 0: la validación es del esquema. */
function parse(value: string): Decimal {
  const match = DECIMAL.exec(value.trim())
  if (!match) return { units: 0n, scale: 0 }
  const fraction = match[2] ?? ''
  return { units: BigInt(match[1] + fraction), scale: fraction.length }
}

const pow10 = (n: number) => 10n ** BigInt(n)

/** División con redondeo HALF_UP (la mitad se aleja de cero, como `RoundingMode.HALF_UP`). `divisor` > 0. */
function divideHalfUp(dividend: bigint, divisor: bigint): bigint {
  const magnitude = dividend < 0n ? -dividend : dividend
  const rounded = (magnitude * 2n + divisor) / (divisor * 2n)
  return dividend < 0n ? -rounded : rounded
}

/** Monto → centavos, redondeando HALF_UP si trae más de 2 decimales. */
export function toCents(amount: string): bigint {
  const { units, scale } = parse(amount)
  return scale <= 2 ? units * pow10(2 - scale) : divideHalfUp(units, pow10(scale - 2))
}

/** Centavos → `"-1234.50"`. */
export function fromCents(cents: bigint): string {
  const digits = (cents < 0n ? -cents : cents).toString().padStart(3, '0')
  return `${cents < 0n ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`
}

/** `cents × porcentaje / 100`, redondeado a centavos. */
function percentOf(cents: bigint, percent: string): bigint {
  const p = parse(percent)
  return divideHalfUp(cents * p.units, 100n * pow10(p.scale))
}

const amountsOf = (subtotal: bigint, discount: bigint, itbis: bigint): Amounts => ({
  subtotal: fromCents(subtotal), discount: fromCents(discount), itbis: fromCents(itbis),
  total: fromCents(subtotal - discount + itbis),
})

export type LineValues = { quantity: string; unitCost: string; discountPercent: string; itbisRate: string }

export function calculateLine({ quantity, unitCost, discountPercent, itbisRate }: LineValues): Amounts {
  const q = parse(quantity)
  const subtotal = divideHalfUp(q.units * toCents(unitCost), pow10(q.scale))
  const discount = percentOf(subtotal, discountPercent)
  return amountsOf(subtotal, discount, percentOf(subtotal - discount, itbisRate))
}

/** Un gasto es un importe sin ITBIS, sin descuento. */
export function calculateExpense({ amount, itbisRate }: { amount: string; itbisRate: string }): Amounts {
  const subtotal = toCents(amount)
  return amountsOf(subtotal, 0n, percentOf(subtotal, itbisRate))
}

/** Suma importes ya redondeados. Sin líneas, todo en 0. */
export function sumAmounts(list: readonly Amounts[]): Amounts {
  let subtotal = 0n
  let discount = 0n
  let itbis = 0n
  for (const a of list) {
    subtotal += toCents(a.subtotal)
    discount += toCents(a.discount)
    itbis += toCents(a.itbis)
  }
  return amountsOf(subtotal, discount, itbis)
}

/** Suma de montos (`"1.10"` + `"2.205"` → redondeado cada uno). */
export const addMoney = (...amounts: readonly string[]) => fromCents(amounts.reduce((sum, a) => sum + toCents(a), 0n))
export const subtractMoney = (a: string, b: string) => fromCents(toCents(a) - toCents(b))
/** La mitad, HALF_UP (el saldo de los datos de ejemplo con pago parcial). */
export const halfOf = (amount: string) => fromCents(divideHalfUp(toCents(amount), 2n))
