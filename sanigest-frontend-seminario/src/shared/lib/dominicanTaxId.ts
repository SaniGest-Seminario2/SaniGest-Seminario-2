/**
 * RNC y cédula dominicanos. Validación portada tal cual de `DominicanTaxId.java` (library `validation`), para que el
 * usuario vea el error antes de enviar; el backend sigue siendo la autoridad.
 */

const RNC_LENGTH = 9
const CEDULA_LENGTH = 11
const RNC_WEIGHTS = [7, 9, 8, 6, 5, 4, 3, 2]

/** Quita guiones y espacios; vacío → null. */
export function normalizeTaxId(value: string | null | undefined): string | null {
  if (value === null || value === undefined) return null
  const digits = value.replace(/-/g, '').replace(/ /g, '').trim()
  return digits === '' ? null : digits
}

function hasDigits(value: string | null, length: number): value is string {
  return value !== null && value.length === length && /^[0-9]+$/.test(value)
}

const digit = (value: string, index: number) => value.charCodeAt(index) - 48

export function isValidRnc(value: string | null | undefined): boolean {
  const rnc = normalizeTaxId(value)
  if (!hasDigits(rnc, RNC_LENGTH)) return false
  let sum = 0
  for (let i = 0; i < RNC_WEIGHTS.length; i++) sum += digit(rnc, i) * RNC_WEIGHTS[i]
  const remainder = sum % 11
  const expected = remainder === 0 ? 2 : remainder === 1 ? 1 : 11 - remainder
  return digit(rnc, RNC_LENGTH - 1) === expected
}

export function isValidCedula(value: string | null | undefined): boolean {
  const cedula = normalizeTaxId(value)
  if (!hasDigits(cedula, CEDULA_LENGTH)) return false
  let sum = 0
  for (let i = 0; i < CEDULA_LENGTH - 1; i++) {
    const product = digit(cedula, i) * (i % 2 === 0 ? 1 : 2)
    sum += product > 9 ? product - 9 : product
  }
  return digit(cedula, CEDULA_LENGTH - 1) === (10 - (sum % 10)) % 10
}

export function isValidTaxId(value: string | null | undefined): boolean {
  return isValidRnc(value) || isValidCedula(value)
}

/** RNC (9 dígitos) como `131-23456-7` y cédula (11) como `223-4455555-3`; cualquier otro valor se deja igual. */
export function formatTaxId(value: string | null | undefined): string {
  const digits = (value ?? '').replace(/\D/g, '')
  if (digits.length === 9) return `${digits.slice(0, 3)}-${digits.slice(3, 8)}-${digits[8]}`
  if (digits.length === 11) return `${digits.slice(0, 3)}-${digits.slice(3, 10)}-${digits[10]}`
  return value ?? ''
}

/** "RNC" para 9 dígitos y "Cédula" para 11. */
export function taxIdLabel(value: string | null | undefined): string {
  return (value ?? '').replace(/\D/g, '').length === 11 ? 'Cédula' : 'RNC'
}
