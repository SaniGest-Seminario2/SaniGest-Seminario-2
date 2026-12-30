import { z } from 'zod'
import { ADDED_TAXES, NO_ADDED_TAXES, withTaxes, type AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { PaymentMethod } from '@/features/shared-ledger/model/types'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, takesReference } from '@/features/shared-ledger/model/types'
import { REFERENCE_MAX, REFERENCE_REQUIRED } from '@/features/shared-ledger/model/schemas'
import { refundable } from '@/features/shared-ledger/model/withholding'
import { maxLengthMessage, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { QUANTITY_MESSAGE } from '@/shared/forms/decimalFields'
import { translator } from '@/shared/i18n'
import {
  addMoney, amountsOf, calculateLineAmounts, divideHalfUp, fromCents, subtractMoney, sumAmounts, taxableOf, toCents, type Amounts,
} from '@/shared/lib/decimal'
import { addQuantities, compareQuantities, formatQuantity, normalizeQuantity, subtractQuantities } from '@/shared/lib/quantity'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import type { ElectronicInvoice, InvoiceDetail, InvoiceLine, IssuerDetails } from './types'

const t = translator('invoices')

/** Credit notes. Contract: the backend's docs/credit-note-api.md. */

export type CreditNoteLine = Omit<InvoiceLine, 'productId'> & {
  /** Position of the line on the invoice, from 0. */
  line: number
}

export type CreditNote = {
  id: string
  /** `NC-000001`. */
  number: string
  /** Series B04 or E34. */
  ncf: string
  invoiceId: string
  invoiceNumber: string
  /** The receipt it modifies. */
  invoiceNcf: string
  customerName: string
  customerTaxId: string | null
  issuerName: string | null
  issuerTaxId: string | null
  issuer: IssuerDetails | null
  /** Issued more than 30 days after the invoice: it does not return the ITBIS. */
  itbisExcluded: boolean
  issueDate: string
  reason: string
  /** The products went back to inventory. */
  restocked: boolean
  lines: CreditNoteLine[]
  totals: Amounts
  /** Those of the invoice, in proportion to what was credited; inside the total. */
  taxes: AddedTaxes
  /** Part of the total that was returned in money; the rest lowered the balance. */
  refunded: string
  refundMethod: PaymentMethod | null
  refundAccount: string | null
  refundReference: string | null
  createdBy: string
  createdAt: string
  /** `null` if it is not electronic. */
  electronic: ElectronicInvoice | null
}

export type CreateCreditNoteRequest = {
  invoiceVersion: number
  reason: string
  restock: boolean
  lines: { line: number; quantity: string }[]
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
export const hasItbis = (lines: readonly Pick<InvoiceLine, 'itbisRate'>[]) => lines.some((l) => toCents(l.itbisRate) > 0n)

export const creditNotePath = (n: Pick<CreditNote, 'id' | 'invoiceId'>) => `/invoices/${n.invoiceId}/credit-notes/${n.id}`

type Credited = { credited: string; total: string }
/** Fully credited: it is no longer worth anything, it is shown as "Anulada". */
export const isAnnulled = ({ credited, total }: Credited) => toCents(credited) > 0n && toCents(credited) === toCents(total)

/** What is left of an issued one can be credited; of an electronic one, once the DGII accepted it. */
export const canBeCredited = (i: InvoiceDetail) =>
  i.status === 'ISSUED' && !isAnnulled({ credited: i.credited, total: i.totals.total })
  && (i.electronic === null || i.electronic.status === 'ACCEPTED' || i.electronic.status === 'ACCEPTED_CONDITIONAL')

/** What is left to credit of each line. */
export function quantitiesLeft(lines: readonly InvoiceLine[], notes: readonly CreditNote[]): string[] {
  return lines.map((line, i) => {
    const credited = notes.flatMap((n) => n.lines).filter((l) => l.line === i).map((l) => normalizeQuantity(l.quantity) ?? '0')
    return subtractQuantities(normalizeQuantity(line.quantity) ?? '0', addQuantities(...credited))
  })
}

/**
 * Amounts of crediting `quantity` of a line: the difference between what is credited after and before. That way
 * several partial notes add up exactly to what was invoiced, without carrying roundings (same rule as the server).
 */
export function creditAmounts(line: InvoiceLine, left: string, quantity: string, withoutItbis = false): Amounts {
  const before = subtractQuantities(normalizeQuantity(line.quantity) ?? '0', left)
  const a = calculateLineAmounts({ ...line, quantity: before })
  const b = calculateLineAmounts({ ...line, quantity: addQuantities(before, quantity) })
  const minus = (key: keyof Amounts) => toCents(b[key]) - toCents(a[key])
  return amountsOf(minus('subtotal'), minus('discount'), withoutItbis ? 0n : minus('itbis'))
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
  const lines = invoice.lines.map((line, i) =>
    (isQuantity(quantities[i] ?? '', left[i]) ? creditAmounts(line, left[i], normalizeQuantity(quantities[i]) as string, withoutItbis) : null))
  const amounts = sumAmounts(lines.filter((line) => line !== null))
  const before = addMoney(...invoice.lines.map((line, i) =>
    taxableOf(calculateLineAmounts({ ...line, quantity: subtractQuantities(normalizeQuantity(line.quantity) ?? '0', left[i]) }))))
  const taxes = creditedTaxes(invoice.taxes, before, taxableOf(amounts), taxableOf(invoice.totals))
  const totals = withTaxes(amounts, taxes)
  const over = toCents(totals.total) - toCents(invoice.balance)
  const settled = subtractMoney(subtractMoney(invoice.totals.total, invoice.credited), invoice.balance)
  return {
    lines, taxes, totals, refund: over > 0n ? refundable(fromCents(over), settled, invoice) : '0.00', applied: over > 0n ? invoice.balance : totals.total,
  }
}

export type CreditNoteFormValues = {
  /** One per invoice line; empty, it is not credited. */
  lines: { quantity: string }[]
  reason: string
  restock: boolean
  refundMethod: PaymentMethod
  refundAccount: string
  refundReference: string
}

export const creditNoteSchema = (invoice: InvoiceDetail, left: readonly string[]) => z.object({
  lines: z.array(z.object({ quantity: z.string().trim() })),
  reason: z.string().trim().min(1, REQUIRED).max(REASON_MAX, maxLengthMessage(REASON_MAX)),
  restock: z.boolean(),
  refundMethod: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  refundAccount: z.string(),
  refundReference: optionalText(REFERENCE_MAX),
}).superRefine((v, ctx) => {
  const fail = (path: PropertyKey[], message: string) => ctx.addIssue({ code: 'custom', path, message })
  v.lines.forEach(({ quantity }, i) => {
    if (quantity === '') return
    const normalized = normalizeQuantity(quantity)
    if (normalized === null || compareQuantities(normalized, '0') === 0) fail(['lines', i, 'quantity'], QUANTITY_MESSAGE)
    else if (compareQuantities(normalized, left[i]) > 0) fail(['lines', i, 'quantity'], onlyLeft(left[i]))
  })
  if (toCents(creditPreview(invoice, left, v.lines.map((l) => l.quantity)).refund) === 0n) return
  if (v.refundAccount === '') fail(['refundAccount'], REQUIRED)
  if (METHODS_WITH_REFERENCE.includes(v.refundMethod) && v.refundReference === '') fail(['refundReference'], REFERENCE_REQUIRED)
})

export function toCreditNoteRequest(invoice: InvoiceDetail, left: readonly string[], v: CreditNoteFormValues): CreateCreditNoteRequest {
  const { refund } = creditPreview(invoice, left, v.lines.map((l) => l.quantity))
  const lines = v.lines.flatMap(({ quantity }, line) => (quantity === '' ? [] : [{ line, quantity: normalizeQuantity(quantity) ?? quantity }]))
  return {
    invoiceVersion: invoice.version, reason: v.reason, lines,
    // A service has no stock to return.
    restock: v.restock && lines.some(({ line }) => invoice.lines[line].productType === 'PRODUCT'),
    ...(toCents(refund) > 0n ? {
      refundMethod: v.refundMethod, refundAccount: v.refundAccount,
      ...(takesReference(v.refundMethod) && v.refundReference ? { refundReference: v.refundReference } : {}),
    } : {}),
  }
}
