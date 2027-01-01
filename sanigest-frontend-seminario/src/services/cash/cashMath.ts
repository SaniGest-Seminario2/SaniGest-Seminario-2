import { fromCents, signedCents, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { TENDERS_WITH_REFERENCE, type TenderInput, type TenderMethod } from '@/types/cash'
import { translator } from '@/shared/i18n'

const t = translator('cash')

/**
 * Rules of the register collection and of the count (those of the mockup's `caja.js`), with exact decimal arithmetic
 * in cents.
 * The form and the mock share them, as the official contract does.
 */

export const MAX_TENDERS = 5
export const REFERENCE_MAX = 50
export const NOTES_MAX = 500

/** Same text as the server's 400 (`tenders: …`). */
export const EXCESS_OVER_CASH = t('excessOverCash')
export const AMOUNT_POSITIVE = t('amountPositive')
export const AMOUNT_REQUIRED = t('amountRequired')
export const REFERENCE_REQUIRED = t('referenceRequired')
export const TENDERS_RANGE = t('tendersRange', { max: MAX_TENDERS })
export const NOTES_REQUIRED = t('notesRequired')
export const COUNTED_REQUIRED = t('countedRequired')
export const FLOAT_REQUIRED = t('floatRequired')

/** A payment method in the form: `account` is the account's id, or empty; `amount`, normalized (`"1234.50"`) or empty. */
export type TenderDraft = { method: TenderMethod; account: string; amount: string; reference: string }

export type CollectionTotals = {
  received: string
  cash: string
  /** `min(received, balance)`. */
  applied: string
  /** `max(0, received − balance)`: it is only given in cash. */
  change: string
  newBalance: string
  /** The excess is greater than the cash received. */
  excessOverCash: boolean
}

const centsOf = (amount: string) => (NORMALIZED_MONEY.test(amount) ? toCents(amount) : 0n)

export function collectionTotals(balance: string, tenders: readonly Pick<TenderDraft, 'method' | 'amount'>[]): CollectionTotals {
  const received = tenders.reduce((sum, tender) => sum + centsOf(tender.amount), 0n)
  const cash = tenders.filter((tender) => tender.method === 'CASH').reduce((sum, tender) => sum + centsOf(tender.amount), 0n)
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

/** Errors of the collection; empty (`valid`) if it meets the contract. */
export function validateCollection(balance: string, tenders: readonly TenderDraft[], notes: string):
  { valid: boolean; errors: CollectionErrors; totals: CollectionTotals } {
  const totals = collectionTotals(balance, tenders)
  const lines = tenders.map((tender): TenderErrors => {
    const tenderErrors: TenderErrors = {}
    if (tender.account === '') tenderErrors.account = REQUIRED
    if (tender.amount === '') tenderErrors.amount = AMOUNT_REQUIRED
    else if (!NORMALIZED_MONEY.test(tender.amount)) tenderErrors.amount = t('amountInvalid')
    else if (toCents(tender.amount) <= 0n) tenderErrors.amount = AMOUNT_POSITIVE
    const ref = tender.reference.trim()
    if (TENDERS_WITH_REFERENCE.includes(tender.method) && ref === '') tenderErrors.reference = REFERENCE_REQUIRED
    else if (ref.length > REFERENCE_MAX) tenderErrors.reference = maxLengthMessage(REFERENCE_MAX)
    return tenderErrors
  })
  const errors: CollectionErrors = { lines }
  if (tenders.length < 1 || tenders.length > MAX_TENDERS) errors.tenders = TENDERS_RANGE
  else if (totals.excessOverCash) errors.tenders = EXCESS_OVER_CASH
  if (notes.trim().length > NOTES_MAX) errors.notes = maxLengthMessage(NOTES_MAX)
  const valid = !errors.tenders && !errors.notes && lines.every((line) => !line.account && !line.amount && !line.reference) && toCents(balance) > 0n
  return { valid, errors, totals }
}

/**
 * What each payment method applies to the invoice, like the server's `CashPolicy.split`: the change is deducted from
 * the cash ones, starting with the **last**. Each one with an applied amount creates an invoice payment (`REC-…`).
 */
export function appliedByTender(balance: string, tenders: readonly Pick<TenderDraft, 'method' | 'amount'>[]): string[] {
  const byTender = tenders.map((tender) => centsOf(tender.amount))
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
 * Form → payment methods of the `POST`. `reference` only goes if it has a value (never in cash): the backend rejects
 * unknown properties, and an empty reference adds nothing.
 */
export const toTenders = (tenders: readonly TenderDraft[]): TenderInput[] =>
  tenders.map((tender) => {
    const reference = tender.method === 'CASH' ? '' : tender.reference.trim()
    return { method: tender.method, account: tender.account, amount: tender.amount, ...(reference === '' ? {} : { reference }) }
  })

/** Difference of the count, `counted − expected`; `null` if there is no amount yet. */
export function cashDifference(countedCash: string, expectedCash: string): string | null {
  if (!NORMALIZED_MONEY.test(countedCash)) return null
  return fromCents(toCents(countedCash) - toCents(expectedCash))
}

export type DifferenceTone = 'even' | 'short' | 'over'
export function differenceTone(difference: string): DifferenceTone {
  const cents = signedCents(difference)
  return cents === 0n ? 'even' : cents < 0n ? 'short' : 'over'
}

/** With a difference other than zero, the notes are required. */
export const closingNotesRequired = (difference: string | null) => difference !== null && differenceTone(difference) !== 'even'
