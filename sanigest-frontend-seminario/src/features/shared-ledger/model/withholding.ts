import { z } from 'zod'
import { AMOUNT_POSITIVE } from '@/shared/forms/decimalFields'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import { fromCents, percentOf, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'

const t = translator('ledger')

/**
 * ISR and ITBIS withholdings the company makes from a supplier when paying them. The concept and the base are sent; the
 * server calculates the amounts with the rate of the payment date (`WithholdingService`): here they are a preview.
 */

export const ISR_CONCEPTS = ['ISR_FEES', 'ISR_RENT', 'ISR_TECHNICAL', 'ISR_OTHER'] as const
export const ITBIS_CONCEPTS = ['ITBIS_INDIVIDUAL', 'ITBIS_PROFESSIONAL', 'ITBIS_SECURITY'] as const
export type IsrConcept = (typeof ISR_CONCEPTS)[number]
export type ItbisConcept = (typeof ITBIS_CONCEPTS)[number]
export type WithholdingConcept = IsrConcept | ItbisConcept

export const CONCEPT_LABELS: Readonly<Record<WithholdingConcept, string>> = {
  ISR_FEES: t('concept_ISR_FEES'), ISR_RENT: t('concept_ISR_RENT'),
  ISR_TECHNICAL: t('concept_ISR_TECHNICAL'), ISR_OTHER: t('concept_ISR_OTHER'),
  ITBIS_INDIVIDUAL: t('concept_ITBIS_INDIVIDUAL'), ITBIS_PROFESSIONAL: t('concept_ITBIS_PROFESSIONAL'),
  ITBIS_SECURITY: t('concept_ITBIS_SECURITY'),
}

/** Rate from `validFrom` on; it applies until the next one of the same concept. */
export type WithholdingRate = { concept: WithholdingConcept; validFrom: string; rate: string }

/** What was withheld in a payment. */
export type WithheldTax = { concept: WithholdingConcept; rate: string; base: string; amount: string }
export type Withholding = { isr: WithheldTax | null; itbis: WithheldTax | null }
/** As it travels in the body: only the taxes that are withheld. */
export type WithholdingInput = { isrConcept?: IsrConcept; isrBase?: string; itbisConcept?: ItbisConcept; itbisBase?: string }

/** What is left to withhold: services without ITBIS and ITBIS invoiced. */
export type Bases = { isr: string; itbis: string }

export type WithholdingValues = {
  withholds: boolean
  withholding: { isrConcept: '' | IsrConcept; isrBase: string; itbisConcept: '' | ItbisConcept; itbisBase: string }
}

export const withholdingShape = {
  withholds: z.boolean(),
  withholding: z.object({
    isrConcept: z.enum(['', ...ISR_CONCEPTS]), isrBase: z.string(), itbisConcept: z.enum(['', ...ITBIS_CONCEPTS]), itbisBase: z.string(),
  }),
}
export const withholdingDefaults = (): WithholdingValues => ({
  withholds: false, withholding: { isrConcept: '', isrBase: '0.00', itbisConcept: '', itbisBase: '0.00' },
})
export const WITHHOLDING_FIELDS = [
  'withholding.isrConcept', 'withholding.isrBase', 'withholding.itbisConcept', 'withholding.itbisBase',
] as const

export const CHOOSE_TAX = t('chooseTax')
export const overBase = (left: string) => t('overBase', { amount: formatMoney(left) })

/** Problems of a supplier's withholding; the server checks the limits that depend on the rate. */
export function withholdingIssues({ withholds, withholding: w }: WithholdingValues, available: Bases): { path: (typeof WITHHOLDING_FIELDS)[number]; message: string }[] {
  if (!withholds) return []
  if (w.isrConcept === '' && w.itbisConcept === '') return [{ path: 'withholding.isrConcept', message: CHOOSE_TAX }]
  const problem = (base: string, left: string) =>
    (base === '' ? REQUIRED : toCents(base) === 0n ? AMOUNT_POSITIVE : toCents(base) > toCents(left) ? overBase(left) : null)
  const isr = w.isrConcept === '' ? null : problem(w.isrBase, available.isr)
  const itbis = w.itbisConcept === '' ? null : problem(w.itbisBase, available.itbis)
  return [
    ...(isr ? [{ path: 'withholding.isrBase' as const, message: isr }] : []),
    ...(itbis ? [{ path: 'withholding.itbisBase' as const, message: itbis }] : []),
  ]
}

/** `undefined` if nothing is withheld: it is not sent. */
export function toWithholding({ withholds, withholding: w }: WithholdingValues): WithholdingInput | undefined {
  if (!withholds || (w.isrConcept === '' && w.itbisConcept === '')) return undefined
  return {
    ...(w.isrConcept === '' ? {} : { isrConcept: w.isrConcept, isrBase: w.isrBase }),
    ...(w.itbisConcept === '' ? {} : { itbisConcept: w.itbisConcept, itbisBase: w.itbisBase }),
  }
}

/** The rate that applies on a date; `null` if there is none. */
export const rateOn = (rates: readonly WithholdingRate[], concept: WithholdingConcept, date: string): string | null =>
  rates.filter((r) => r.concept === concept && r.validFrom <= date).sort((a, b) => b.validFrom.localeCompare(a.validFrom))[0]?.rate ?? null

/** Amounts with the rate of the payment date. */
export function calculateWithholding(input: WithholdingInput | undefined, rates: readonly WithholdingRate[], date: string): Withholding {
  const tax = (concept: WithholdingConcept | undefined, base = '0.00'): WithheldTax | null => {
    if (concept === undefined) return null
    const rate = rateOn(rates, concept, date) ?? '0.00'
    return { concept, rate, base, amount: fromCents(percentOf(toCents(base), rate)) }
  }
  return { isr: tax(input?.isrConcept, input?.isrBase), itbis: tax(input?.itbisConcept, input?.itbisBase) }
}

/** Norma General 02-2026: from this date on, what Norma 02-05 sets is not withheld from a company that invoiced with an e-CF. */
export const ELECTRONIC_EXEMPTION = '2026-09-16'
const EXEMPT: readonly WithholdingConcept[] = ['ITBIS_PROFESSIONAL', 'ITBIS_SECURITY']
type Supplier = { taxId: string | null; ncf: string | null; date: string }
export const isElectronicCompany = ({ taxId, ncf, date }: Supplier) =>
  taxId?.length === 9 && ncf?.trim().toUpperCase().startsWith('E') === true && date >= ELECTRONIC_EXEMPTION
export const itbisConceptsFor = (supplier: Supplier) =>
  ITBIS_CONCEPTS.filter((c) => !isElectronicCompany(supplier) || !EXEMPT.includes(c))

type Withheld = { isrWithheld: string; itbisWithheld: string }
export const hasWithheld = (w: Withheld) => toCents(w.isrWithheld) + toCents(w.itbisWithheld) > 0n
/** For the records: what was withheld is inside what was paid or collected. Without withholdings, nothing. */
export const withheldIndicators = (w: Withheld, doc: DocumentTranslator = translator('documents')) => [
  { label: doc('isrWithheld'), amount: w.isrWithheld }, { label: doc('itbisWithheld'), amount: w.itbisWithheld },
].filter((i) => toCents(i.amount) > 0n).map(({ label, amount }) => ({ label, value: formatMoney(amount) }))

/**
 * The money that is returned when a note exceeds the balance: never more than what moved, because what was withheld did
 * not reach the other party.
 */
export function refundable(over: string, settled: string, w: Withheld): string {
  const moved = toCents(settled) - toCents(w.isrWithheld) - toCents(w.itbisWithheld)
  const cents = toCents(over) < moved ? toCents(over) : moved
  return fromCents(cents > 0n ? cents : 0n)
}
