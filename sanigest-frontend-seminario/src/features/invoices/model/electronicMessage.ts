import { translator } from '@/shared/i18n'

const t = translator('invoices')

/** The code of `ElectronicInvoiceService` and the answers of the simulated DGII, which writes them in Spanish. */
const MESSAGES = new Map([
  ['NOT_RESPONDING', 'electronic_WAITING'],
  ['El RNC del comprador no está activo en la DGII', 'electronic_BUYER_INACTIVE'],
  ['El rango no está autorizado para la empresa', 'electronic_RANGE_UNAUTHORIZED'],
  ['El correo del comprador no tiene un formato válido', 'electronic_BUYER_EMAIL'],
] as const)

/** The DGII's answer in the user's language; one we do not know is shown as the DGII wrote it. */
export function electronicMessage(message: string): string {
  const key = (MESSAGES as ReadonlyMap<string, typeof MESSAGES extends Map<string, infer K> ? K : never>).get(message)
  return key ? t(key) : message
}
