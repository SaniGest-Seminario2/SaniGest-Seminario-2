import { z } from 'zod'
import {
  addedTaxesFormValues, addedTaxesOf, addedTaxesShape, NO_ADDED_TAXES, type AddedTaxes, type AddedTaxesFormValues,
} from '@/features/shared-ledger/model/addedTaxes'
import { moneyField } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { addMoney, subtractMoney, toCents } from '@/shared/lib/decimal'

const t = translator('purchases')

/** What the 606 asks for about an invoice besides the ITBIS invoiced (the backend's `PurchaseTaxes` and `PurchasePolicy`). */
export type PurchaseTaxes = AddedTaxes & {
  /** Part of the ITBIS invoiced; together they do not exceed it. The rest is credited in full. */
  itbisToCost: string
  itbisProportional: string
}

export const NO_TAXES: PurchaseTaxes = { ...NO_ADDED_TAXES, itbisToCost: '0.00', itbisProportional: '0.00' }

export const ITBIS_PARTS = [
  { name: 'itbisToCost', label: t('itbisPart_itbisToCost'), short: t('itbisPartShort_itbisToCost') },
  { name: 'itbisProportional', label: t('itbisPart_itbisProportional'), short: t('itbisPartShort_itbisProportional') },
] as const

/** What is done with the invoice's ITBIS. With `SPLIT` each part is typed. */
export const ITBIS_USES = ['ADVANCE', 'COST', 'PROPORTIONAL', 'SPLIT'] as const
export type ItbisUse = (typeof ITBIS_USES)[number]
export const ITBIS_USE_LABELS: Readonly<Record<ItbisUse, string>> = {
  ADVANCE: t('itbisUse_ADVANCE'), COST: t('itbisUse_COST'), PROPORTIONAL: t('itbisUse_PROPORTIONAL'), SPLIT: t('itbisUse_SPLIT'),
}
export const OVER_ITBIS = t('overItbis')

export type TaxesFormValues = PurchaseTaxes & AddedTaxesFormValues & {
  itbisUse: ItbisUse
}

const money = moneyField()
export const taxesShape = z.object({
  ...addedTaxesShape,
  itbisUse: z.enum(ITBIS_USES), itbisToCost: money, itbisProportional: money,
})

/** Form → amounts. With all the ITBIS in a single destination, its amount is the calculated one. */
export function taxesOf(v: TaxesFormValues, itbis: string): PurchaseTaxes {
  const part = (use: ItbisUse, written: string) => (v.itbisUse === use ? itbis : v.itbisUse === 'SPLIT' ? written : '0.00')
  return { ...addedTaxesOf(v), itbisToCost: part('COST', v.itbisToCost), itbisProportional: part('PROPORTIONAL', v.itbisProportional) }
}

const isZero = (amount: string) => toCents(amount) === 0n
export const hasTaxes = (t: PurchaseTaxes) => Object.values(t).some((amount) => !isZero(amount))

export const itbisExceeded = (t: PurchaseTaxes, itbis: string) => toCents(addMoney(t.itbisToCost, t.itbisProportional)) > toCents(itbis)

/** What is stored (or nothing) → form. */
export function taxesFormValues(taxes: PurchaseTaxes = NO_TAXES, itbis = '0.00'): TaxesFormValues {
  const { itbisToCost, itbisProportional, selectiveTax, otherTaxes, legalTip } = taxes
  const all = (amount: string) => toCents(amount) === toCents(itbis)
  return {
    itbisToCost, itbisProportional, ...addedTaxesFormValues({ selectiveTax, otherTaxes, legalTip }),
    itbisUse: isZero(itbisToCost) && isZero(itbisProportional) ? 'ADVANCE' : all(itbisToCost) ? 'COST' : all(itbisProportional) ? 'PROPORTIONAL' : 'SPLIT',
  }
}

/** ITBIS creditable in advance, as the DGII calculates it: the invoiced one minus the one taken to cost. */
export const advanceOf = (itbis: string, t: PurchaseTaxes) => subtractMoney(itbis, t.itbisToCost)
