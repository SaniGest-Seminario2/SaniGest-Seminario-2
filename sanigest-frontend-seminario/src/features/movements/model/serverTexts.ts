import { translator, type Translator } from '@/shared/i18n'
import type { MovementOrigin, MovementType } from './types'

/**
 * Texts billing-service stores and sends in Spanish (`MovementPolicy`, `CashFlowPolicy`, `SupplierPaymentMovementService` and the
 * `Movement` view). They are sent and filtered as is; only what is seen is translated.
 */

const t = translator('movements')

export const BANK_INTEREST = 'Intereses bancarios'
export const BANK_FEES = 'Comisiones bancarias'
/** Categories of a manual movement. An internal transfer has none. */
export const MANUAL_CATEGORIES: Readonly<Record<MovementType, readonly string[]>> = {
  INCOME: ['Aportación de socios', 'Préstamo recibido', BANK_INTEREST, 'Otros ingresos'],
  EXPENSE: ['Retiro de socios', 'Amortización de préstamo', BANK_FEES, 'Pago de impuestos', 'Otros egresos'],
  INTERNAL_TRANSFER: [],
}

const CATEGORIES = new Map([
  ['Aportación de socios', 'category_CONTRIBUTION'], ['Préstamo recibido', 'category_LOAN'], [BANK_INTEREST, 'category_BANK_INTEREST'],
  ['Otros ingresos', 'category_OTHER_INCOME'], ['Retiro de socios', 'category_WITHDRAWAL'],
  ['Amortización de préstamo', 'category_LOAN_REPAYMENT'], [BANK_FEES, 'category_BANK_FEES'], ['Pago de impuestos', 'category_TAXES'],
  ['Otros egresos', 'category_OTHER_EXPENSES'], ['Cobros de clientes', 'origin_COLLECTION'], ['Ventas de contado', 'origin_CASH_SALE'],
  ['Devoluciones a clientes', 'category_REFUNDS'], ['Compras de mercancía', 'category_GOODS'], ['Otros gastos', 'category_OTHER_COSTS'],
  ['Devoluciones de proveedores', 'category_SUPPLIER_REFUNDS'], ['Devoluciones de activos', 'category_ASSET_REFUNDS'],
  ['Electricidad', 'category_ELECTRICITY'], ['Alquiler', 'category_RENT'], ['Internet y telefonía', 'category_TELECOM'],
  ['Transporte', 'category_TRANSPORT'], ['Mantenimiento', 'category_MAINTENANCE'], ['Publicidad', 'category_ADVERTISING'],
  ['Servicios profesionales', 'category_PROFESSIONAL_SERVICES'], ['Equipos informáticos', 'category_IT_EQUIPMENT'],
  ['Mobiliario', 'category_FURNITURE'], ['Maquinaria', 'category_MACHINERY'], ['Vehículos', 'category_VEHICLES'],
  ['Otros activos', 'category_OTHER_ASSETS'],
] as const satisfies readonly (readonly [string, string])[])

/** A category's name; an unknown one is shown as it arrives. */
export function categoryLabel(category: string, text: Translator<'movements'> = t): string {
  const key = (CATEGORIES as ReadonlyMap<string, CategoryKey>).get(category)
  return key ? text(key) : category
}
type CategoryKey = typeof CATEGORIES extends Map<string, infer K> ? K : never

/** The concepts the server sets when there is none written by a person. */
const CONCEPTS = [
  [/^Cobro de (\S+)$/, 'concept_COLLECTION'], [/^()Venta de contado$/, 'concept_CASH_SALE'], [/^Devolución de (\S+)$/, 'concept_REFUND'],
  [/^Nota de débito de (\S+)$/, 'concept_DEBIT_NOTE'], [/^Pago de (\S+)$/, 'concept_PAYMENT'],
] as const

/** A movement's concept. A manual one's was written by someone: it is not touched. */
export function conceptLabel({ origin, concept }: { origin: MovementOrigin; concept: string }, text: Translator<'movements'> = t): string {
  if (origin === 'MANUAL') return concept
  for (const [pattern, key] of CONCEPTS) {
    const match = pattern.exec(concept)
    if (match) return text(key, { number: match[1] })
  }
  return concept
}
