/**
 * Dominican RNC and national ID. Validation ported as is from `DominicanTaxId.java` (`validation` library), so that
 * the user sees the error before submitting; the backend is still the authority.
 */

const RNC_LENGTH = 9
const CEDULA_LENGTH = 11
const RNC_WEIGHTS = [7, 9, 8, 6, 5, 4, 3, 2]

/** Removes dashes and spaces; empty → null. */
export function normalizeTaxId(value: string | null | undefined): string | null {
  if (value === null || value === undefined) return null
  const digits = value.replace(/-/g, '').replace(/ /g, '').trim()
  return digits === '' ? null : digits
}

function hasDigits(value: string | null, length: number): value is string {
  return value !== null && value.length === length && /^[0-9]+$/.test(value)
}

const digitAt = (value: string, index: number) => value.charCodeAt(index) - 48

export function isValidRnc(value: string | null | undefined): boolean {
  const rnc = normalizeTaxId(value)
  if (!hasDigits(rnc, RNC_LENGTH)) return false
  let sum = 0
  for (let i = 0; i < RNC_WEIGHTS.length; i++) sum += digitAt(rnc, i) * RNC_WEIGHTS[i]
  const remainder = sum % 11
  const expected = remainder === 0 ? 2 : remainder === 1 ? 1 : 11 - remainder
  return digitAt(rnc, RNC_LENGTH - 1) === expected
}

export function isValidCedula(value: string | null | undefined): boolean {
  const cedula = normalizeTaxId(value)
  if (!hasDigits(cedula, CEDULA_LENGTH)) return false
  let sum = 0
  for (let i = 0; i < CEDULA_LENGTH - 1; i++) {
    const product = digitAt(cedula, i) * (i % 2 === 0 ? 1 : 2)
    sum += product > 9 ? product - 9 : product
  }
  return digitAt(cedula, CEDULA_LENGTH - 1) === (10 - (sum % 10)) % 10
}

export function isValidTaxId(value: string | null | undefined): boolean {
  return isValidRnc(value) || isValidCedula(value)
}

/** RNC (9 digits) as `131-23456-7` and national ID (11) as `223-4455555-3`; any other value is left the same. */
export function formatTaxId(value: string | null | undefined): string {
  const digits = (value ?? '').replace(/\D/g, '')
  if (digits.length === 9) return `${digits.slice(0, 3)}-${digits.slice(3, 8)}-${digits[8]}`
  if (digits.length === 11) return `${digits.slice(0, 3)}-${digits.slice(3, 10)}-${digits[10]}`
  return value ?? ''
}

/** "RNC" for 9 digits and "Cédula" for 11. */
export function taxIdLabel(value: string | null | undefined): string {
  return (value ?? '').replace(/\D/g, '').length === 11 ? 'Cédula' : 'RNC'
}
