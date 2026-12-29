import { z } from 'zod'
import { moneyField } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import { addMoney, toCents, type Amounts } from '@/shared/lib/decimal'

const doc = translator('documents')

/** Lo que una venta o una compra suma al total además del importe y su ITBIS. El 606 y el 607 lo piden por separado. */
export type AddedTaxes = { selectiveTax: string; otherTaxes: string; legalTip: string }

export const NO_ADDED_TAXES: AddedTaxes = { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '0.00' }

/** En el orden de sus columnas del 606 y el 607. */
export const ADDED_TAXES = [
  { name: 'selectiveTax', label: doc('tax_selectiveTax'), short: doc('taxShort_selectiveTax') },
  { name: 'otherTaxes', label: doc('tax_otherTaxes'), short: doc('taxShort_otherTaxes') },
  { name: 'legalTip', label: doc('tax_legalTip'), short: doc('taxShort_legalTip') },
] as const

export const addedTaxes = (t: AddedTaxes) => addMoney(t.selectiveTax, t.otherTaxes, t.legalTip)
export const hasAddedTaxes = (t: AddedTaxes) => toCents(addedTaxes(t)) > 0n
/** Los que tienen importe. */
export const usedTaxes = (t: AddedTaxes) => ADDED_TAXES.filter(({ name }) => Number(t[name]) !== 0)
export const withTaxes = (amounts: Amounts, t: AddedTaxes): Amounts => ({ ...amounts, total: addMoney(amounts.total, addedTaxes(t)) })

export type AddedTaxesFormValues = AddedTaxes & {
  /** El documento trae alguno. Sin marcar, lo escrito no cuenta. */
  added: boolean
}

const money = moneyField()
export const addedTaxesShape = { added: z.boolean(), selectiveTax: money, otherTaxes: money, legalTip: money }

/** Formulario → importes. */
export const addedTaxesOf = ({ added, selectiveTax, otherTaxes, legalTip }: AddedTaxesFormValues): AddedTaxes =>
  (added ? { selectiveTax, otherTaxes, legalTip } : NO_ADDED_TAXES)
/** Lo guardado (o nada) → formulario. */
export const addedTaxesFormValues = (taxes: AddedTaxes = NO_ADDED_TAXES): AddedTaxesFormValues => ({ ...taxes, added: hasAddedTaxes(taxes) })
