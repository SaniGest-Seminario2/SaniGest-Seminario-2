import type { Schemas } from '@/types/api'
import { z } from 'zod'
import { ADDED_TAXES, NO_ADDED_TAXES, withTaxes } from '@/services/shared-ledger/addedTaxes'
import { type AddedTaxes, type PaymentMethod, METHODS_WITH_REFERENCE, PAYMENT_METHODS, takesReference } from '@/types/sharedLedger'
import { REFERENCE_MAX, REFERENCE_REQUIRED } from '@/schemas/sharedLedger'
import { fromOwnUnit } from '@/services/products/units'
import { refundableAmount } from '@/services/shared-ledger/withholding'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { QUANTITY_MESSAGE } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import {
  addMoney, amountsOf, calculateLineAmounts, divideHalfUp, fromCents, subtractMoney, sumAmounts, taxableOf, toCents, type LineAmounts,
} from '@/shared/lib/decimal'
import { addQuantities, compareQuantities, formatQuantity, normalizeQuantity, subtractQuantities } from '@/shared/lib/quantity'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import type { InvoiceDetail, InvoiceLine } from '@/types/invoices'

const t = translator('invoices')

/** Credit notes. */

export type CreditNoteLine = Schemas['CreditNoteBody.Line']

export type CreditNote = Schemas['CreditNoteBody']

export type CreateCreditNoteRequest = {
  invoiceVersion: number
  reason: string
  restock: boolean
  lines: { line: number; quantity: string; serials?: string[] }[]
  /** Only if the note exceeds the outstanding balance. */
  refundMethod?: PaymentMethod
  refundAccount?: string
  refundReference?: string
}

export const REASON_MAX = 500
export const NOTHING_TO_CREDIT = t('nothingToCredit')
/** Same text as the server's 400. */
export const onlyLeft = (quantity: string) => t('onlyLeft', { quantity: formatQuantity(quantity) })
/** After these calendar days from the invoice, the note only refunds the price (DGII rule; the server decides). */
export const ITBIS_DAYS = 30
export const excludesItbis = (invoice: Pick<InvoiceDetail, 'issueDate'>) => addDays(invoice.issueDate, ITBIS_DAYS) < todayIso()
/** If there is ITBIS to lose: an exempt invoice or one at 0 % does not change. */
export const hasItbis = (lines: readonly Pick<InvoiceLine, 'itbisRate'>[]) => lines.some((line) => toCents(line.itbisRate) > 0n)

export const creditNotePath = (count: Pick<CreditNote, 'id' | 'invoiceId'>) => `/invoices/${count.invoiceId}/credit-notes/${count.id}`

type CreditedInvoice = { credited: string; total: string }
/** Fully credited: it is no longer worth anything, it is shown as "Anulada". */
export const isAnnulled = ({ credited, total }: CreditedInvoice) => toCents(credited) > 0n && toCents(credited) === toCents(total)

/** What is left of an issued one can be credited; of an electronic one, once the DGII accepted it. */
export const canBeCredited = (invoiceDetail: InvoiceDetail) =>
  invoiceDetail.status === 'ISSUED' && !isAnnulled({ credited: invoiceDetail.credited, total: invoiceDetail.totals.total })
  && (invoiceDetail.electronic === null || invoiceDetail.electronic.status === 'ACCEPTED' || invoiceDetail.electronic.status === 'ACCEPTED_CONDITIONAL')

/** What is left to credit of each line. */
export function quantitiesLeft(lines: readonly InvoiceLine[], notes: readonly CreditNote[]): string[] {
  return lines.map((line, index) => {
    const credited = notes.flatMap((note) => note.lines).filter((line) => line.line === index).map((line) => normalizeQuantity(line.quantity) ?? '0')
    return subtractQuantities(normalizeQuantity(line.quantity) ?? '0', addQuantities(...credited))
  })
}

/** Serial numbers left to credit of each line. Empty if the line has none. */
export const serialsLeft = (lines: readonly InvoiceLine[], notes: readonly CreditNote[]): string[][] => lines.map((line, index) => {
  const credited = new Set(notes.flatMap((note) => note.lines).filter((line) => line.line === index).flatMap((line) => line.serials))
  return line.serials.filter((serial) => !credited.has(serial))
})

/** What a number of units with serial numbers is in the unit of their line, never more than what is left. */
export function creditedQuantity(units: number, { unitFactor }: Pick<InvoiceLine, 'unitFactor'>, left: string): string {
  const quantity = fromOwnUnit(String(units), unitFactor, 'HALF_UP')
  return compareQuantities(quantity, left) > 0 ? left : quantity
}

/**
 * Amounts of crediting `quantity` of a line: the difference between what is credited after and before. That way
 * several partial notes add up exactly to what was invoiced, without carrying roundings (same rule as the server).
 */
export function creditAmounts(line: InvoiceLine, left: string, quantity: string, withoutItbis = false): LineAmounts {
  const before = subtractQuantities(normalizeQuantity(line.quantity) ?? '0', left)
  const amounts = calculateLineAmounts({ ...line, quantity: before })
  const right = calculateLineAmounts({ ...line, quantity: addQuantities(before, quantity) })
  const centsDifference = (key: keyof LineAmounts) => toCents(right[key]) - toCents(amounts[key])
  return amountsOf(centsDifference('subtotal'), centsDifference('discount'), withoutItbis ? 0n : centsDifference('itbis'))
}

const isQuantity = (value: string, left: string) => {
  const quantity = normalizeQuantity(value)
  return quantity !== null && compareQuantities(quantity, '0') > 0 && compareQuantities(quantity, left) <= 0
}

/**
 * Part of the tip and other taxes that is credited, in proportion to the amount without ITBIS: also the difference
 * between after and before. `before` is the amount without ITBIS of the earlier notes.
 */
export function creditedTaxes(taxes: AddedTaxes, before: string, credited: string, invoiced: string): AddedTaxes {
  const net = toCents(invoiced)
  if (net === 0n) return NO_ADDED_TAXES
  const upTo = (tax: string, amount: string) => divideHalfUp(toCents(tax) * toCents(amount), net)
  return Object.fromEntries(ADDED_TAXES.map(({ name }) =>
    [name, fromCents(upTo(taxes[name], addMoney(before, credited)) - upTo(taxes[name], before))])) as AddedTaxes
}

/** What lowers the balance and what must be returned, with the typed quantities (the invalid ones do not count). */
export function creditPreview(invoice: InvoiceDetail, left: readonly string[], quantities: readonly string[]) {
  const withoutItbis = excludesItbis(invoice)
  /** Per invoice line; `null` if it is not credited. */
  const lines = invoice.lines.map((line, index) =>
    (isQuantity(quantities[index] ?? '', left[index]) ? creditAmounts(line, left[index], normalizeQuantity(quantities[index]) as string, withoutItbis) : null))
  const amounts = sumAmounts(lines.filter((line) => line !== null))
  const before = addMoney(...invoice.lines.map((line, index) =>
    taxableOf(calculateLineAmounts({ ...line, quantity: subtractQuantities(normalizeQuantity(line.quantity) ?? '0', left[index]) }))))
  const taxes = creditedTaxes(invoice.taxes, before, taxableOf(amounts), taxableOf(invoice.totals))
  const totals = withTaxes(amounts, taxes)
  const over = toCents(totals.total) - toCents(invoice.balance)
  const settled = subtractMoney(subtractMoney(invoice.totals.total, invoice.credited), invoice.balance)
  return {
    lines, taxes, totals, refund: over > 0n ? refundableAmount(fromCents(over), settled, invoice) : '0.00', applied: over > 0n ? invoice.balance : totals.total,
  }
}

export type CreditNoteFormValues = {
  /** One per invoice line; empty, it is not credited. With serial numbers, the quantity is how many come back. */
  lines: { quantity: string; serials: string[] }[]
  reason: string
  restock: boolean
  refundMethod: PaymentMethod
  refundAccount: string
  refundReference: string
}

export const creditNoteSchema = (invoice: InvoiceDetail, left: readonly string[]) => z.object({
  lines: z.array(z.object({ quantity: z.string().trim(), serials: z.array(z.string()) })),
  reason: z.string().trim().min(1, REQUIRED).max(REASON_MAX, maxLengthMessage(REASON_MAX)),
  restock: z.boolean(),
  refundMethod: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  refundAccount: z.string(),
  refundReference: optionalText(REFERENCE_MAX),
}).superRefine((values, context) => {
  const addProblem = (path: PropertyKey[], message: string) => context.addIssue({ code: 'custom', path, message })
  values.lines.forEach(({ quantity }, index) => {
    if (quantity === '') return
    const normalized = normalizeQuantity(quantity)
    if (normalized === null || compareQuantities(normalized, '0') === 0) addProblem(['lines', index, 'quantity'], QUANTITY_MESSAGE)
    else if (compareQuantities(normalized, left[index]) > 0) addProblem(['lines', index, 'quantity'], onlyLeft(left[index]))
  })
  if (toCents(creditPreview(invoice, left, values.lines.map((line) => line.quantity)).refund) === 0n) return
  if (values.refundAccount === '') addProblem(['refundAccount'], REQUIRED)
  if (METHODS_WITH_REFERENCE.includes(values.refundMethod) && values.refundReference === '') addProblem(['refundReference'], REFERENCE_REQUIRED)
})

export function toCreditNoteRequest(invoice: InvoiceDetail, left: readonly string[], creditNoteFormValues: CreditNoteFormValues): CreateCreditNoteRequest {
  const { refund } = creditPreview(invoice, left, creditNoteFormValues.lines.map((line) => line.quantity))
  const lines = creditNoteFormValues.lines.flatMap(({ quantity, serials }, line) =>
    (quantity === '' ? [] : [{ line, quantity: normalizeQuantity(quantity) ?? quantity, ...(serials.length > 0 && { serials }) }]))
  return {
    invoiceVersion: invoice.version, reason: creditNoteFormValues.reason, lines,
    // A service has no stock to return.
    restock: creditNoteFormValues.restock && lines.some(({ line }) => invoice.lines[line].productType === 'PRODUCT'),
    ...(toCents(refund) > 0n ? {
      refundMethod: creditNoteFormValues.refundMethod, refundAccount: creditNoteFormValues.refundAccount,
      ...(takesReference(creditNoteFormValues.refundMethod) && creditNoteFormValues.refundReference ? { refundReference: creditNoteFormValues.refundReference } : {}),
    } : {}),
  }
}
