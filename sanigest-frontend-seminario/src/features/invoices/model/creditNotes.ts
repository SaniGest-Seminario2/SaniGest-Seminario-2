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

/** Notas de crédito. Contrato: docs/credit-note-api.md del backend. */

export type CreditNoteLine = Omit<InvoiceLine, 'productId'> & {
  /** Posición de la línea en la factura, desde 0. */
  line: number
}

export type CreditNote = {
  id: string
  /** `NC-000001`. */
  number: string
  /** Serie B04 o E34. */
  ncf: string
  invoiceId: string
  invoiceNumber: string
  /** El comprobante que modifica. */
  invoiceNcf: string
  customerName: string
  customerTaxId: string | null
  issuerName: string | null
  issuerTaxId: string | null
  issuer: IssuerDetails | null
  /** Emitida a más de 30 días de la factura: no devuelve el ITBIS. */
  itbisExcluded: boolean
  issueDate: string
  reason: string
  /** Los productos volvieron al inventario. */
  restocked: boolean
  lines: CreditNoteLine[]
  totals: Amounts
  /** Los de la factura, en proporción a lo acreditado; dentro del total. */
  taxes: AddedTaxes
  /** Parte del total que se devolvió en dinero; el resto bajó el saldo. */
  refunded: string
  refundMethod: PaymentMethod | null
  refundAccount: string | null
  refundReference: string | null
  createdBy: string
  createdAt: string
  /** `null` si no es electrónica. */
  electronic: ElectronicInvoice | null
}

export type CreateCreditNoteRequest = {
  invoiceVersion: number
  reason: string
  restock: boolean
  lines: { line: number; quantity: string }[]
  /** Solo si la nota supera el saldo pendiente. */
  refundMethod?: PaymentMethod
  refundAccount?: string
  refundReference?: string
}

export const REASON_MAX = 500
export const NOTHING_TO_CREDIT = t('nothingToCredit')
/** Mismo texto que el 400 del servidor. */
export const onlyLeft = (quantity: string) => t('onlyLeft', { quantity: formatQuantity(quantity) })
/** Pasados estos días calendario desde la factura, la nota restituye solo el precio (regla de la DGII; decide el servidor). */
export const ITBIS_DAYS = 30
export const excludesItbis = (invoice: Pick<InvoiceDetail, 'issueDate'>) => addDays(invoice.issueDate, ITBIS_DAYS) < todayIso()
/** Si hay ITBIS que perder: una factura exenta o al 0 % no cambia. */
export const hasItbis = (lines: readonly Pick<InvoiceLine, 'itbisRate'>[]) => lines.some((l) => toCents(l.itbisRate) > 0n)

export const creditNotePath = (n: Pick<CreditNote, 'id' | 'invoiceId'>) => `/invoices/${n.invoiceId}/credit-notes/${n.id}`

type Credited = { credited: string; total: string }
/** Acreditada entera: ya no vale nada, se muestra como "Anulada". */
export const isAnnulled = ({ credited, total }: Credited) => toCents(credited) > 0n && toCents(credited) === toCents(total)

/** Se puede acreditar lo que quede de una emitida; una electrónica, cuando la DGII la aceptó. */
export const canBeCredited = (i: InvoiceDetail) =>
  i.status === 'ISSUED' && !isAnnulled({ credited: i.credited, total: i.totals.total })
  && (i.electronic === null || i.electronic.status === 'ACCEPTED' || i.electronic.status === 'ACCEPTED_CONDITIONAL')

/** Lo que falta por acreditar de cada línea. */
export function quantitiesLeft(lines: readonly InvoiceLine[], notes: readonly CreditNote[]): string[] {
  return lines.map((line, i) => {
    const credited = notes.flatMap((n) => n.lines).filter((l) => l.line === i).map((l) => normalizeQuantity(l.quantity) ?? '0')
    return subtractQuantities(normalizeQuantity(line.quantity) ?? '0', addQuantities(...credited))
  })
}

/**
 * Importes de acreditar `quantity` de una línea: la diferencia entre lo acreditado después y antes. Así varias notas
 * parciales suman exactamente lo facturado, sin arrastrar redondeos (misma regla que el servidor).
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
 * Parte de la propina y otros impuestos que se acredita, en proporción al importe sin ITBIS: también la diferencia entre
 * después y antes. `before` es el importe sin ITBIS de las notas anteriores.
 */
export function creditedTaxes(taxes: AddedTaxes, before: string, credited: string, invoiced: string): AddedTaxes {
  const net = toCents(invoiced)
  if (net === 0n) return NO_ADDED_TAXES
  const upTo = (tax: string, amount: string) => divideHalfUp(toCents(tax) * toCents(amount), net)
  return Object.fromEntries(ADDED_TAXES.map(({ name }) =>
    [name, fromCents(upTo(taxes[name], addMoney(before, credited)) - upTo(taxes[name], before))])) as AddedTaxes
}

/** Lo que baja el saldo y lo que hay que devolver, con las cantidades escritas (las no válidas no cuentan). */
export function creditPreview(invoice: InvoiceDetail, left: readonly string[], quantities: readonly string[]) {
  const withoutItbis = excludesItbis(invoice)
  /** Por línea de la factura; `null` si no se acredita. */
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
  /** Una por línea de la factura; vacía, no se acredita. */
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
    // Un servicio no tiene existencias que devolver.
    restock: v.restock && lines.some(({ line }) => invoice.lines[line].productType === 'PRODUCT'),
    ...(toCents(refund) > 0n ? {
      refundMethod: v.refundMethod, refundAccount: v.refundAccount,
      ...(takesReference(v.refundMethod) && v.refundReference ? { refundReference: v.refundReference } : {}),
    } : {}),
  }
}
