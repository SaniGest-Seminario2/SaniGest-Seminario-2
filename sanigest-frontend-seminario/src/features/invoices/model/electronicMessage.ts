import { translator } from '@/shared/i18n'

const t = translator('invoices')

/** Texts billing-service stores in Spanish (`ElectronicInvoiceService` and `SimulatedElectronicInvoiceProvider`). */
const MESSAGES = new Map([
  ['La DGII no responde. Se reintenta automáticamente', 'electronic_WAITING'],
  ['El RNC del comprador no está activo en la DGII', 'electronic_BUYER_INACTIVE'],
  ['El rango no está autorizado para la empresa', 'electronic_RANGE_UNAUTHORIZED'],
  ['El correo del comprador no tiene un formato válido', 'electronic_BUYER_EMAIL'],
] as const)

/** The DGII's answer in the user's language; one we do not know is shown as the DGII wrote it. */
export function electronicMessage(message: string): string {
  const key = (MESSAGES as ReadonlyMap<string, typeof MESSAGES extends Map<string, infer K> ? K : never>).get(message)
  return key ? t(key) : message
}
