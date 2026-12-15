/** RNC (9 dígitos) como `1-31-23456-7` y cédula (11) como `001-1234567-8`; cualquier otro valor se deja igual. */
export function formatTaxId(value: string | null | undefined): string {
  const digits = (value ?? '').replace(/\D/g, '')
  if (digits.length === 9) return `${digits[0]}-${digits.slice(1, 3)}-${digits.slice(3, 8)}-${digits[8]}`
  if (digits.length === 11) return `${digits.slice(0, 3)}-${digits.slice(3, 10)}-${digits[10]}`
  return value ?? ''
}
