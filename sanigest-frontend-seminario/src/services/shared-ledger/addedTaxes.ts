import type { AddedTaxes } from '@/types/sharedLedger'
import { z } from 'zod'
import { moneyField } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { addMoney, toCents, type LineAmounts } from '@/shared/lib/decimal'

const doc = translator('documents')

export const NO_ADDED_TAXES: AddedTaxes = { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '0.00' }

/** In the order of their columns in the 606 and the 607. */
export const ADDED_TAXES = [
  { name: 'selectiveTax', label: doc('tax_selectiveTax'), short: doc('taxShort_selectiveTax') },
  { name: 'otherTaxes', label: doc('tax_otherTaxes'), short: doc('taxShort_otherTaxes') },
  { name: 'legalTip', label: doc('tax_legalTip'), short: doc('taxShort_legalTip') },
] as const

export const addedTaxes = (addedTaxes: AddedTaxes) => addMoney(addedTaxes.selectiveTax, addedTaxes.otherTaxes, addedTaxes.legalTip)
export const hasAddedTaxes = (taxes: AddedTaxes) => toCents(addedTaxes(taxes)) > 0n
/** The ones that have an amount. */
export const usedTaxes = (addedTaxes: AddedTaxes) => ADDED_TAXES.filter(({ name }) => Number(addedTaxes[name]) !== 0)
export const withTaxes = (amounts: LineAmounts, taxes: AddedTaxes): LineAmounts => ({ ...amounts, total: addMoney(amounts.total, addedTaxes(taxes)) })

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
