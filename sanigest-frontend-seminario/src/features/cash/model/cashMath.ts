import { fromCents, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { TENDERS_WITH_REFERENCE, type TenderInput, type TenderMethod } from './types'

/**
 * Reglas del cobro en caja y del arqueo (las de `caja.js` de la maqueta), con aritmética decimal exacta en centavos.
 * Las comparten el formulario y el mock, como hace el contrato oficial.
 */

export const MAX_TENDERS = 5
export const REFERENCE_MAX = 50
export const NOTES_MAX = 500

/** Mismo texto que el 400 del servidor (`tenders: …`). */
export const EXCESS_OVER_CASH = 'El excedente no puede superar el efectivo recibido'
export const AMOUNT_POSITIVE = 'Debe ser mayor que 0'
export const AMOUNT_REQUIRED = 'Escribe el monto recibido'
export const REFERENCE_REQUIRED = 'Es obligatoria con transferencia o cheque'
export const TENDERS_RANGE = `Entre 1 y ${MAX_TENDERS} medios de pago`
export const NOTES_REQUIRED = 'Explica la diferencia del arqueo'
export const COUNTED_REQUIRED = 'Escribe el efectivo contado'
export const FLOAT_REQUIRED = 'Escribe el fondo inicial'

/** Un medio en el formulario: `account` es el id de la cuenta, o vacío; `amount`, normalizado (`"1234.50"`) o vacío. */
export type TenderDraft = { method: TenderMethod; account: string; amount: string; reference: string }

export type CollectionTotals = {
  received: string
  cash: string
  /** `min(recibido, saldo)`. */
  applied: string
  /** `max(0, recibido − saldo)`: solo se entrega en efectivo. */
  change: string
  newBalance: string
  /** El excedente supera el efectivo recibido. */
  excessOverCash: boolean
}

const centsOf = (amount: string) => (NORMALIZED_MONEY.test(amount) ? toCents(amount) : 0n)

export function collectionTotals(balance: string, tenders: readonly Pick<TenderDraft, 'method' | 'amount'>[]): CollectionTotals {
  const received = tenders.reduce((sum, t) => sum + centsOf(t.amount), 0n)
  const cash = tenders.filter((t) => t.method === 'CASH').reduce((sum, t) => sum + centsOf(t.amount), 0n)
  const saldo = toCents(balance)
  const applied = received < saldo ? received : saldo
  const change = received > saldo ? received - saldo : 0n
  return {
    received: fromCents(received), cash: fromCents(cash), applied: fromCents(applied), change: fromCents(change),
    newBalance: fromCents(saldo - applied), excessOverCash: change > cash,
  }
}

export type TenderErrors = { account?: string; amount?: string; reference?: string }
export type CollectionErrors = { tenders?: string; lines: TenderErrors[]; notes?: string }

/** Errores del cobro; vacío (`valid`) si cumple el contrato. */
export function validateCollection(balance: string, tenders: readonly TenderDraft[], notes: string):
  { valid: boolean; errors: CollectionErrors; totals: CollectionTotals } {
  const totals = collectionTotals(balance, tenders)
  const lines = tenders.map((t): TenderErrors => {
    const e: TenderErrors = {}
    if (t.account === '') e.account = REQUIRED
    if (t.amount === '') e.amount = AMOUNT_REQUIRED
    else if (!NORMALIZED_MONEY.test(t.amount)) e.amount = 'Debe ser un monto válido con 2 decimales'
    else if (toCents(t.amount) <= 0n) e.amount = AMOUNT_POSITIVE
    const ref = t.reference.trim()
    if (TENDERS_WITH_REFERENCE.includes(t.method) && ref === '') e.reference = REFERENCE_REQUIRED
    else if (ref.length > REFERENCE_MAX) e.reference = maxLengthMessage(REFERENCE_MAX)
    return e
  })
  const errors: CollectionErrors = { lines }
  if (tenders.length < 1 || tenders.length > MAX_TENDERS) errors.tenders = TENDERS_RANGE
  else if (totals.excessOverCash) errors.tenders = EXCESS_OVER_CASH
  if (notes.trim().length > NOTES_MAX) errors.notes = maxLengthMessage(NOTES_MAX)
  const valid = !errors.tenders && !errors.notes && lines.every((l) => !l.account && !l.amount && !l.reference) && toCents(balance) > 0n
  return { valid, errors, totals }
}

/**
 * Lo que cada medio aplica a la factura, como `CashPolicy.split` del servidor: el cambio se descuenta de los medios en
 * efectivo, empezando por el **último**. Cada medio con importe aplicado crea un cobro de factura (`REC-…`).
 */
export function appliedByTender(balance: string, tenders: readonly Pick<TenderDraft, 'method' | 'amount'>[]): string[] {
  const byTender = tenders.map((t) => centsOf(t.amount))
  let pending = toCents(collectionTotals(balance, tenders).change)
  for (let i = tenders.length - 1; i >= 0 && pending > 0n; i--) {
    if (tenders[i].method !== 'CASH') continue
    const used = pending < byTender[i] ? pending : byTender[i]
    byTender[i] -= used
    pending -= used
  }
  return byTender.map(fromCents)
}

/**
 * Formulario → medios del `POST`. `reference` solo va si tiene valor (nunca en efectivo): el backend rechaza propiedades
 * desconocidas, y una referencia vacía no aporta nada.
 */
export const toTenders = (tenders: readonly TenderDraft[]): TenderInput[] =>
  tenders.map((t) => {
    const reference = t.method === 'CASH' ? '' : t.reference.trim()
    return { method: t.method, account: t.account, amount: t.amount, ...(reference === '' ? {} : { reference }) }
  })

/** Diferencia del arqueo, `contado − esperado`; `null` si aún no hay monto. */
export function cashDifference(countedCash: string, expectedCash: string): string | null {
  if (!NORMALIZED_MONEY.test(countedCash)) return null
  return fromCents(toCents(countedCash) - toCents(expectedCash))
}

export type DifferenceTone = 'even' | 'short' | 'over'
export function differenceTone(difference: string): DifferenceTone {
  const cents = toCents(difference.replace(/^-/, '')) * (difference.startsWith('-') ? -1n : 1n)
  return cents === 0n ? 'even' : cents < 0n ? 'short' : 'over'
}

/** Con diferencia distinta de cero, las notas son obligatorias. */
export const closingNotesRequired = (difference: string | null) => difference !== null && differenceTone(difference) !== 'even'
