import { translator } from '@/shared/i18n'
import { isValidCedula, isValidRnc, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { normalizeMoney } from '@/shared/lib/money'

const t = translator('imports')

export const AMBIGUOUS_AMOUNT = t('ambiguousAmount')
export const INVALID_DATE = t('invalidDate')

/** `1.250,50` o `850,5`: al quitar la coma como separador de miles saldría otro importe. */
export const hasDecimalComma = (text: string) => /,\d{1,2}$|\..*,/.test(text)

/** Importe normalizado; `''` si está vacío y el texto original si no es un importe. */
export const amountOf = (text: string) => (text === '' ? '' : normalizeMoney(text) ?? text)

/** Excel guarda como número una cédula sin guiones y pierde los ceros del principio. */
export function restoreZeros(value: string): string {
  const digits = normalizeTaxId(value) ?? ''
  const cedula = digits.padStart(11, '0')
  return /^\d{8,10}$/.test(digits) && !isValidRnc(digits) && isValidCedula(cedula) ? cedula : value
}

/** Días de Excel (1 = 1900-01-01, con su 29 de febrero de 1900 inexistente) hasta el 1970-01-01. */
const EXCEL_EPOCH = 25_569
/** Del 2000-01-01 al 2099-12-31: un número fuera de ahí es un error de columna, no una fecha. */
const SERIAL = { min: 36_526, max: 73_050 }

/**
 * Fecha de una celda → `AAAA-MM-DD`; `null` si no lo es. Excel guarda las fechas como un número de días; como texto se
 * admite `día/mes/año` (también con `-` o `.` y con el año de dos cifras) y `AAAA-MM-DD`.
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
