/**
 * Importes de documentos comerciales (compras, facturas) con aritmética decimal exacta (`BigInt`), nunca con `number`.
 * Es la regla de los contratos (`PurchaseCalculator` en purchasing-service; la misma propuesta para facturas), que
 * aplica el servidor: en los formularios es solo una vista previa. Cada importe de línea se redondea a 2 decimales
 * HALF_UP antes de sumarse:
 *
 *   subtotal = round2(cantidad × precio unitario)
 *   descuento = round2(subtotal × descuento% / 100)
 *   itbis = round2((subtotal − descuento) × tasa / 100)
 *   total = subtotal − descuento + itbis
 *
 * y los totales del documento son las sumas de esos importes ya redondeados.
 */

/** Dinero: string con 2 decimales. */
export type Amounts = { subtotal: string; discount: string; itbis: string; total: string }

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
export function divideHalfUp(dividend: bigint, divisor: bigint): bigint {
  const magnitude = dividend < 0n ? -dividend : dividend
  const rounded = (magnitude * 2n + divisor) / (divisor * 2n)
  return dividend < 0n ? -rounded : rounded
}

/** Monto → centavos, redondeando HALF_UP si trae más de 2 decimales. */
export function toCents(amount: string): bigint {
  const { units, scale } = parse(amount)
  return scale <= 2 ? units * pow10(2 - scale) : divideHalfUp(units, pow10(scale - 2))
}

/** Como {@link toCents}, para importes que pueden ser negativos (un saldo, una pérdida). Inverso de {@link fromCents}. */
export const signedCents = (amount: string): bigint => (amount.startsWith('-') ? -toCents(amount.slice(1)) : toCents(amount))

/** Centavos → `"-1234.50"`. */
export function fromCents(cents: bigint): string {
  const digits = (cents < 0n ? -cents : cents).toString().padStart(3, '0')
  return `${cents < 0n ? '-' : ''}${digits.slice(0, -2)}.${digits.slice(-2)}`
}

/** `cents × porcentaje / 100`, redondeado a centavos. */
export function percentOf(cents: bigint, percent: string): bigint {
  const p = parse(percent)
  return divideHalfUp(cents * p.units, 100n * pow10(p.scale))
}

export const amountsOf = (subtotal: bigint, discount: bigint, itbis: bigint): Amounts => ({
  subtotal: fromCents(subtotal), discount: fromCents(discount), itbis: fromCents(itbis),
  total: fromCents(subtotal - discount + itbis),
})

export type LineAmountsInput = { quantity: string; unitPrice: string; discountPercent: string; itbisRate: string }

/** Importes de una línea: `unitPrice` es el costo en una compra y el precio de venta en una factura. */
export function calculateLineAmounts({ quantity, unitPrice, discountPercent, itbisRate }: LineAmountsInput): Amounts {
  const q = parse(quantity)
  const subtotal = divideHalfUp(q.units * toCents(unitPrice), pow10(q.scale))
  const discount = percentOf(subtotal, discountPercent)
  return amountsOf(subtotal, discount, percentOf(subtotal - discount, itbisRate))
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
/** Base imponible de una línea: subtotal − descuento. */
export const taxableOf = (a: Amounts) => subtractMoney(a.subtotal, a.discount)
