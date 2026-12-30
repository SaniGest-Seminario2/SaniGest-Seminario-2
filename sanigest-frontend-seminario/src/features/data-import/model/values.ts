import { translator } from '@/shared/i18n'
import { isValidCedula, isValidRnc, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { normalizeMoney } from '@/shared/lib/money'

const t = translator('imports')

export const AMBIGUOUS_AMOUNT = t('ambiguousAmount')
export const INVALID_DATE = t('invalidDate')

/** `1.250,50` or `850,5`: removing the comma as a thousands separator would give another amount. */
export const hasDecimalComma = (text: string) => /,\d{1,2}$|\..*,/.test(text)

/** Normalized amount; `''` if it is empty and the original text if it is not an amount. */
export const amountOf = (text: string) => (text === '' ? '' : normalizeMoney(text) ?? text)

/** Excel stores a national ID without hyphens as a number and loses the leading zeros. */
export function restoreZeros(value: string): string {
  const digits = normalizeTaxId(value) ?? ''
  const cedula = digits.padStart(11, '0')
  return /^\d{8,10}$/.test(digits) && !isValidRnc(digits) && isValidCedula(cedula) ? cedula : value
}

/** Excel days (1 = 1900-01-01, with its nonexistent February 29, 1900) up to 1970-01-01. */
const EXCEL_EPOCH = 25_569
/** From 2000-01-01 to 2099-12-31: a number outside that is a wrong column, not a date. */
const SERIAL = { min: 36_526, max: 73_050 }

/**
 * A cell's date → `YYYY-MM-DD`; `null` if it is not one. Excel stores dates as a number of days; as text,
 * `day/month/year` is accepted (also with `-` or `.` and with a two-digit year) and `YYYY-MM-DD`.
 */
export function dateOf(text: string): string | null {
  if (/^\d{5}(\.\d+)?$/.test(text)) {
    const serial = Math.floor(Number(text))
    return serial >= SERIAL.min && serial <= SERIAL.max ? new Date((serial - EXCEL_EPOCH) * 86_400_000).toISOString().slice(0, 10) : null
  }
  const iso = /^(\d{4})-(\d{2})-(\d{2})(?:[T ].*)?$/.exec(text)
  const local = /^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4}|\d{2})$/.exec(text)
  const parts = iso ? [iso[1], iso[2], iso[3]] : local && [local[3].padStart(4, '20'), local[2], local[1]]
  if (!parts) return null
  const date = parts.map((part) => part.padStart(2, '0')).join('-')
  const real = new Date(`${date}T00:00:00Z`)
  return !Number.isNaN(real.getTime()) && real.toISOString().startsWith(date) ? date : null
}
