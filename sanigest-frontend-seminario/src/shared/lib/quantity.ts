/**
 * Cantidades (existencias, mínimos): string decimal sin ceros sobrantes (`"120"`, `"2.5"`). Como el dinero, nunca pasan
 * por `number`. Los decimales admitidos los decide `general.quantityDecimals` de la configuración de la empresa.
 */

/** Los que se usan si la configuración no se puede leer. */
export const DEFAULT_QUANTITY_DECIMALS = 2
/** Máximo que admite la configuración. */
export const QUANTITY_MAX_DECIMALS = 4
export const QUANTITY_MAX_INTEGER_DIGITS = 12

/** `" 1,250.50 "` → `"1250.5"`. Null si no es una cantidad no negativa (letras, signo, vacío, demasiados dígitos). */
export function normalizeQuantity(input: string): string | null {
  const match = /^(\d+)(?:\.(\d*))?$/.exec(input.replace(/[\s,]/g, ''))
  if (!match) return null
  const integer = match[1].replace(/^0+(?=\d)/, '')
  if (integer.length > QUANTITY_MAX_INTEGER_DIGITS) return null
  const fraction = (match[2] ?? '').replace(/0+$/, '')
  return fraction ? `${integer}.${fraction}` : integer
}

/** Decimales significativos de una cantidad ya normalizada. */
export const quantityScale = (value: string) => value.split('.')[1]?.length ?? 0

/** Cantidad normalizada → entero en unidades de 10^-scale. */
export function quantityUnits(value: string, scale: number): bigint {
  const [integer, fraction = ''] = value.split('.')
  return BigInt(integer + fraction.padEnd(scale, '0'))
}

/** Negativo, cero o positivo, como un comparador. Ambas ya normalizadas. */
export function compareQuantities(a: string, b: string): number {
  const scale = Math.max(quantityScale(a), quantityScale(b))
  const difference = quantityUnits(a, scale) - quantityUnits(b, scale)
  return difference < 0n ? -1 : difference > 0n ? 1 : 0
}

/** Entero en unidades de 10^-scale → cantidad normalizada. */
function fromUnits(value: bigint, scale: number): string {
  const units = value.toString().padStart(scale + 1, '0')
  const integer = scale === 0 ? units : units.slice(0, -scale)
  const fraction = scale === 0 ? '' : units.slice(-scale).replace(/0+$/, '')
  return fraction ? `${integer}.${fraction}` : integer
}

/** `a - b`, o `"0"` si el resultado es negativo. Ambas ya normalizadas. */
export function subtractQuantities(a: string, b: string): string {
  const scale = Math.max(quantityScale(a), quantityScale(b))
  const difference = quantityUnits(a, scale) - quantityUnits(b, scale)
  return difference <= 0n ? '0' : fromUnits(difference, scale)
}

/** Suma de cantidades ya normalizadas, normalizada. */
export function addQuantities(...values: readonly string[]): string {
  const scale = Math.max(0, ...values.map(quantityScale))
  return fromUnits(values.reduce((sum, v) => sum + quantityUnits(v, scale), 0n), scale)
}

/** `"1250.50"` → `"1,250.5"`. Si no es válida, la devuelve tal cual. */
export function formatQuantity(value: string): string {
  const normalized = normalizeQuantity(value)
  if (normalized === null) return value
  const [integer, fraction] = normalized.split('.')
  const grouped = integer.replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return fraction ? `${grouped}.${fraction}` : grouped
}

/** `"-2.5"` → `"−2.5"`; `"120"` → `"+120"`; `"0"` → `"0"`. */
export const formatSignedQuantity = (value: string) =>
  (value.startsWith('-') ? `−${formatQuantity(value.slice(1))}` : value === '0' ? value : `+${formatQuantity(value)}`)
