/**
 * Quantities (stock, minimums): decimal string without trailing zeros (`"120"`, `"2.5"`). Like money, they never go
 * through `number`. The accepted decimals are decided by `general.quantityDecimals` of the company's settings.
 */

/** The ones used if the settings cannot be read. */
export const DEFAULT_QUANTITY_DECIMALS = 2
/** Maximum the settings accept. */
export const QUANTITY_MAX_DECIMALS = 4
export const QUANTITY_MAX_INTEGER_DIGITS = 12

/** `" 1,250.50 "` → `"1250.5"`. Null if it is not a non-negative quantity (letters, sign, empty, too many digits). */
export function normalizeQuantity(input: string): string | null {
  const match = /^(\d+)(?:\.(\d*))?$/.exec(input.replace(/[\s,]/g, ''))
  if (!match) return null
  const integer = match[1].replace(/^0+(?=\d)/, '')
  if (integer.length > QUANTITY_MAX_INTEGER_DIGITS) return null
  const fraction = (match[2] ?? '').replace(/0+$/, '')
  return fraction ? `${integer}.${fraction}` : integer
}

/** Significant decimals of an already normalized quantity. */
export const quantityScale = (value: string) => value.split('.')[1]?.length ?? 0

/** Normalized quantity → integer in units of 10^-scale. */
export function quantityUnits(value: string, scale: number): bigint {
  const [integer, fraction = ''] = value.split('.')
  return BigInt(integer + fraction.padEnd(scale, '0'))
}

/** Negative, zero or positive, like a comparator. Both already normalized. */
export function compareQuantities(left: string, right: string): number {
  const scale = Math.max(quantityScale(left), quantityScale(right))
  const difference = quantityUnits(left, scale) - quantityUnits(right, scale)
  return difference < 0n ? -1 : difference > 0n ? 1 : 0
}

/** Integer in units of 10^-scale → normalized quantity. */
function fromUnits(value: bigint, scale: number): string {
  const units = value.toString().padStart(scale + 1, '0')
  const integer = scale === 0 ? units : units.slice(0, -scale)
  const fraction = scale === 0 ? '' : units.slice(-scale).replace(/0+$/, '')
  return fraction ? `${integer}.${fraction}` : integer
}

/** `a - b`, or `"0"` if the result is negative. Both already normalized. */
export function subtractQuantities(left: string, right: string): string {
  const scale = Math.max(quantityScale(left), quantityScale(right))
  const difference = quantityUnits(left, scale) - quantityUnits(right, scale)
  return difference <= 0n ? '0' : fromUnits(difference, scale)
}

/** Sum of already normalized quantities, normalized. */
export function addQuantities(...values: readonly string[]): string {
  const scale = Math.max(0, ...values.map(quantityScale))
  return fromUnits(values.reduce((sum, value) => sum + quantityUnits(value, scale), 0n), scale)
}

/** `"1250.50"` → `"1,250.5"`; `"-3"` → `"−3"` (stock that is owed). If it is not valid, it returns it as is. */
export function formatQuantity(value: string): string {
  if (/^-\d/.test(value)) return `−${formatQuantity(value.slice(1))}`
  const normalized = normalizeQuantity(value)
  if (normalized === null) return value
  const [integer, fraction] = normalized.split('.')
  const grouped = integer.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return fraction ? `${grouped}.${fraction}` : grouped
}

/** `"-2.5"` → `"−2.5"`; `"120"` → `"+120"`; `"0"` → `"0"`. */
export const formatSignedQuantity = (value: string) =>
  (value.startsWith('-') || value === '0' ? formatQuantity(value) : `+${formatQuantity(value)}`)
