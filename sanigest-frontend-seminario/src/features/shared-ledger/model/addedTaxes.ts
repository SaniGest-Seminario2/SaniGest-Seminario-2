import type { Schemas } from '@/shared/api'
import { z } from 'zod'
import { moneyField } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { addMoney, toCents, type Amounts } from '@/shared/lib/decimal'

const doc = translator('documents')

/** What a sale or a purchase adds to the total besides the amount and its ITBIS. The 606 and the 607 ask for it separately. */
export type AddedTaxes = Schemas['AddedTaxesBody']

export const NO_ADDED_TAXES: AddedTaxes = { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '0.00' }

/** In the order of their columns in the 606 and the 607. */
export const ADDED_TAXES = [
  { name: 'selectiveTax', label: doc('tax_selectiveTax'), short: doc('taxShort_selectiveTax') },
  { name: 'otherTaxes', label: doc('tax_otherTaxes'), short: doc('taxShort_otherTaxes') },
  { name: 'legalTip', label: doc('tax_legalTip'), short: doc('taxShort_legalTip') },
] as const

export const addedTaxes = (t: AddedTaxes) => addMoney(t.selectiveTax, t.otherTaxes, t.legalTip)
export const hasAddedTaxes = (t: AddedTaxes) => toCents(addedTaxes(t)) > 0n
/** The ones that have an amount. */
export const usedTaxes = (t: AddedTaxes) => ADDED_TAXES.filter(({ name }) => Number(t[name]) !== 0)
export const withTaxes = (amounts: Amounts, t: AddedTaxes): Amounts => ({ ...amounts, total: addMoney(amounts.total, addedTaxes(t)) })

export type AddedTaxesFormValues = AddedTaxes & {
  /** The document carries some. Unchecked, what was typed does not count. */
  added: boolean
}

const money = moneyField()
export const addedTaxesShape = { added: z.boolean(), selectiveTax: money, otherTaxes: money, legalTip: money }

/** Form → amounts. */
export const addedTaxesOf = ({ added, selectiveTax, otherTaxes, legalTip }: AddedTaxesFormValues): AddedTaxes =>
  (added ? { selectiveTax, otherTaxes, legalTip } : NO_ADDED_TAXES)
/** What is stored (or nothing) → form. */
export const addedTaxesFormValues = (taxes: AddedTaxes = NO_ADDED_TAXES): AddedTaxesFormValues => ({ ...taxes, added: hasAddedTaxes(taxes) })
