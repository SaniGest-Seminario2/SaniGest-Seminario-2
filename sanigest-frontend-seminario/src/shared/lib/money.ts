/**
 * Dinero en el frontend: siempre como string decimal con 2 decimales (`"1234.56"`), igual que lo recibe el backend
 * (`BigDecimal`, escala 2, HALF_UP). Ninguna función pasa por `parseFloat`/`Number`: un `double` no representa
 * exactamente montos como 0.1 y redondearía distinto que el servidor.
 */

/** Dígitos enteros admitidos: cabe en un `NUMERIC(15,2)`. */
export const MONEY_MAX_INTEGER_DIGITS = 13

/** Forma normalizada que viaja al backend. */
export const NORMALIZED_MONEY = new RegExp(`^\\d{1,${MONEY_MAX_INTEGER_DIGITS}}\\.\\d{2}$`)

/** Suma 1 a un número escrito como cadena de dígitos (`"199"` → `"200"`). */
function incrementDigits(digits: string): string {
  const chars = digits.split('')
  for (let i = chars.length - 1; i >= 0; i--) {
    if (chars[i] === '9') {
      chars[i] = '0'
    } else {
      chars[i] = String(Number(chars[i]) + 1)
      return chars.join('')
    }
  }
  return `1${chars.join('')}`
}

/**
 * Convierte lo que escribe o pega el usuario (`"1,234.5"`, `"RD$ 10"`, `""`) en `"1234.50"`. Vacío es `"0.00"`.
 * Más de 2 decimales se redondean HALF_UP, como en el servidor. Devuelve null si no es un monto no negativo válido
 * (letras, signo, varios puntos).
 */
export function normalizeMoney(input: string): string | null {
  const cleaned = input.replace(/RD\$/gi, '').replace(/[\s,]/g, '')
  if (cleaned === '' || cleaned === '.') return '0.00'
  const match = /^(\d*)(?:\.(\d*))?$/.exec(cleaned)
  if (!match) return null
  const integer = (match[1] ?? '').replace(/^0+(?=\d)/, '') || '0'
  const fraction = match[2] ?? ''
  if (fraction.length <= 2) {
    return `${integer}.${fraction.padEnd(2, '0')}`
  }
  // Redondeo HALF_UP sobre la cadena: se decide con el tercer decimal y se acarrea sobre los dígitos.
  let cents = `${integer}${fraction.slice(0, 2)}`
  if (fraction[2] >= '5') cents = incrementDigits(cents)
  const whole = cents.slice(0, -2).replace(/^0+(?=\d)/, '') || '0'
  return `${whole}.${cents.slice(-2)}`
}

/**
 * `"1234.5"` → `"1,234.50"` (formato es-DO: coma de miles y punto decimal). Acepta negativos (una pérdida calculada,
 * `"-50"` → `"-50.00"`). Si no es válido, lo devuelve tal cual.
 */
export function formatMoneyAmount(value: string): string {
  if (/^-\d/.test(value)) return `-${formatMoneyAmount(value.slice(1))}`
  const normalized = normalizeMoney(value)
  if (normalized === null) return value
  const [integer, fraction] = normalized.split('.')
  return `${integer.replace(/\B(?=(\d{3})+(?!\d))/g, ',')}.${fraction}`
}

/** `"1234.5"` → `"RD$ 1,234.50"`. */
export function formatMoney(value: string): string {
  return `RD$ ${formatMoneyAmount(value)}`
}

/**
 * Limpia el texto mientras se escribe: solo dígitos y un punto, sin signo (no hay montos negativos), hasta 2
 * decimales (el tercero se descarta: no se puede escribir) y como máximo {@link MONEY_MAX_INTEGER_DIGITS} enteros.
 * Las comas se quitan, para aceptar montos pegados con separador de miles.
 */
export function sanitizeMoneyDraft(text: string): string {
  const kept = text.replace(/[^\d.]/g, '')
  const dot = kept.indexOf('.')
  if (dot === -1) return kept.slice(0, MONEY_MAX_INTEGER_DIGITS)
  const integer = kept.slice(0, dot).slice(0, MONEY_MAX_INTEGER_DIGITS)
  const fraction = kept.slice(dot + 1).replace(/\./g, '').slice(0, 2)
  return `${integer}.${fraction}`
}
