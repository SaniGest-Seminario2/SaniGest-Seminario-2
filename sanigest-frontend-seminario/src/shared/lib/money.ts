/**
 * Money in the frontend: always as a decimal string with 2 decimals (`"1234.56"`), the same as the backend
 * receives it (`BigDecimal`, scale 2, HALF_UP). No function goes through `parseFloat`/`Number`: a `double` does
 * not represent amounts like 0.1 exactly and would round differently from the server.
 */

/** Integer digits accepted: it fits in a `NUMERIC(15,2)`. */
export const MONEY_MAX_INTEGER_DIGITS = 13

/** Normalized form that travels to the backend. */
export const NORMALIZED_MONEY = new RegExp(`^\\d{1,${MONEY_MAX_INTEGER_DIGITS}}\\.\\d{2}$`)

/** Adds 1 to a number written as a string of digits (`"199"` → `"200"`). */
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
 * Turns what the user types or pastes (`"1,234.5"`, `"RD$ 10"`, `""`) into `"1234.50"`. Empty is `"0.00"`.
 * More than 2 decimals are rounded HALF_UP, as on the server. It returns null if it is not a valid non-negative
 * amount (letters, sign, several points).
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
  // HALF_UP rounding on the string: it is decided with the third decimal and carried over the digits.
  let cents = `${integer}${fraction.slice(0, 2)}`
  if (fraction[2] >= '5') cents = incrementDigits(cents)
  const whole = cents.slice(0, -2).replace(/^0+(?=\d)/, '') || '0'
  return `${whole}.${cents.slice(-2)}`
}

/**
 * `"1234.5"` → `"1,234.50"` (es-DO format: thousands comma and decimal point). It accepts negatives (a calculated
 * loss, `"-50"` → `"-50.00"`). If it is not valid, it returns it as is.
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
 * Cleans the text while it is typed: only digits and one point, without a sign (there are no negative amounts), up
 * to 2 decimals (the third one is discarded: it cannot be typed) and at most {@link MONEY_MAX_INTEGER_DIGITS}
 * integer digits.
 * The commas are removed, to accept amounts pasted with a thousands separator.
 */
export function sanitizeMoneyDraft(text: string): string {
  const kept = text.replace(/[^\d.]/g, '')
  const dot = kept.indexOf('.')
  if (dot === -1) return kept.slice(0, MONEY_MAX_INTEGER_DIGITS)
  const integer = kept.slice(0, dot).slice(0, MONEY_MAX_INTEGER_DIGITS)
  const fraction = kept.slice(dot + 1).replace(/\./g, '').slice(0, 2)
  return `${integer}.${fraction}`
}
