import type { Schemas } from '@/types/api'
import { z } from 'zod'
import { REFERENCE_REQUIRED } from '@/schemas/sharedLedger'
import { cashPaymentShape } from '@/services/shared-ledger/cashPayment'
import { type CashPaymentInput, type AddedTaxes, METHODS_WITH_REFERENCE, takesReference, type PaymentMethod } from '@/types/sharedLedger'
import {
  ADDED_TAXES, addedTaxes, addedTaxesOf, addedTaxesShape, hasAddedTaxes, type AddedTaxesFormValues,
} from '@/services/shared-ledger/addedTaxes'
import { refundableAmount } from '@/services/shared-ledger/withholding'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE, decimalsMessage, moneyField, QUANTITY_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/lib/businessDate'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import { addMoney, fromCents, percentOf, subtractMoney, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { compareQuantities, formatQuantity, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import { DUE_BEFORE_DOCUMENT } from '@/schemas/purchases'
import type { PurchaseDetail, ReceptionLine } from '@/types/purchases'

const t = translator('purchases')
const doc = translator('documents')

/**
 * A supplier's credit and debit notes (the backend's docs/supplier-note-api.md). The rules are those of
 * `SupplierNotePolicy` and `SupplierNoteService`, shared by the form and the mock.
 */

export const NOTE_KINDS = ['CREDIT', 'DEBIT'] as const
export type SupplierNoteKind = (typeof NOTE_KINDS)[number]
export const NOTE_KIND_LABELS: Readonly<Record<SupplierNoteKind, string>> = { CREDIT: doc('creditNote'), DEBIT: doc('debitNote') }

export type SupplierNote = Schemas['SupplierNoteBody']

/** `GET /companies/{companyId}/purchases/{id}/supplier-notes`. */
export type SupplierNotes = Schemas['SupplierNotesBody']

export type CreateSupplierNoteRequest = CashPaymentInput & {
  kind: SupplierNoteKind
  ncf: string
  noteDate: string
  reason: string
  goodsAmount: string
  servicesAmount: string
  itbis: string
  taxes?: AddedTaxes
  returned?: { productId: string; quantity: string; serials?: string[] }[]
  /** The one the returned goods leave from. Without it, that of the purchase. */
  warehouseId?: string
  purchaseVersion: number
}

export type SupplierNoteFormValues = {
  kind: SupplierNoteKind
  ncf: string
  noteDate: string
  reason: string
  goodsAmount: string
  servicesAmount: string
  itbis: string
  taxes: AddedTaxesFormValues
  /** Quantity per product. Empty or 0: it was not returned. */
  returned: Record<string, string>
  /** Per product, the ones that are returned: the quantity is how many there are. */
  returnedSerials: Record<string, string[]>
  paymentMethod: PaymentMethod
  paymentAccount: string
  paymentReference: string
}

export const REASON_MAX = 500
/** The supplier rounds the ITBIS per line: its sum may go over 18 % by cents. */
const ITBIS_TOLERANCE = 100n
const NCF: Readonly<Record<SupplierNoteKind, RegExp>> = { CREDIT: /^(?:B04\d{8}|E34\d{10})$/, DEBIT: /^(?:B03\d{8}|E33\d{10})$/ }
export const NCF_MESSAGES: Readonly<Record<SupplierNoteKind, string>> = {
  CREDIT: t('noteNcf_CREDIT'), DEBIT: t('noteNcf_DEBIT'),
}
/** The ITBIS is calculated with the rate; `OTHER` allows typing it when the document carries another amount. */
export const NOTE_ITBIS_RATES = ['18', '16', '0', 'OTHER'] as const
export type NoteItbisRate = (typeof NOTE_ITBIS_RATES)[number]
export const NOTE_ITBIS_LABELS: Readonly<Record<NoteItbisRate, string>> = { 18: '18%', 16: '16%', 0: t('noItbis'), OTHER: t('otherAmount') }
export const noteItbis = (goods: string, services: string, rate: Exclude<NoteItbisRate, 'OTHER'>) =>
  fromCents(percentOf(toCents(goods) + toCents(services), rate))
/** The purchase's rate, except for rounding cents; `OTHER` if it mixes several. */
export function itbisRateOf(part: Pick<PurchaseDetail, 'goodsAmount' | 'servicesAmount' | 'itbis'>): NoteItbisRate {
  const itbis = toCents(part.itbis)
  if (itbis === 0n) return '0'
  return (['18', '16'] as const).find((rate) => {
    const gap = toCents(noteItbis(part.goodsAmount, part.servicesAmount, rate)) - itbis
    return gap <= 5n && gap >= -5n
  }) ?? 'OTHER'
}
export const ITBIS_OVER_RATE = t('itbisOverRate')
export const overTotal = (left: string) => t('noteOverTotal', { amount: formatMoney(left) })
export const overItbis = (left: string) => t('noteOverItbis', { amount: formatMoney(left) })
export const overTax = (left: string) => t('noteOverTax', { amount: formatMoney(left) })
export const overReceived = (left: string) => t('overReceived', { quantity: formatQuantity(left) })

/** Total of the operation with its notes. */
export const netTotal = (part: Pick<PurchaseDetail, 'total' | 'credited' | 'debited'>) => subtractMoney(addMoney(part.total, part.debited), part.credited)

/** What its notes add up to, for the purchase's record and the payable's. Without notes, nothing. */
export const noteIndicators = (part: Pick<PurchaseDetail, 'credited' | 'debited'>, d: DocumentTranslator = doc) => [
  { label: d('creditNotes'), amount: part.credited, sign: '−' }, { label: d('debitNotes'), amount: part.debited, sign: '+' },
].filter((count) => toCents(count.amount) > 0n).map(({ label, amount, sign }) => ({ label, value: `${sign}${formatMoney(amount)}` }))

type PurchaseBalance = Pick<PurchaseDetail, 'balance' | 'paymentCondition' | 'total' | 'credited' | 'debited' | 'isrWithheld' | 'itbisWithheld'>
type NoteAmounts = Pick<SupplierNoteFormValues, 'kind' | 'goodsAmount' | 'servicesAmount' | 'itbis'> & { taxes: AddedTaxes }

/** What the note would do, like `Purchase.applyNote`: the server calculates it the same way. */
export function notePreview(part: PurchaseBalance, noteAmounts: NoteAmounts) {
  const total = addMoney(noteAmounts.goodsAmount, noteAmounts.servicesAmount, noteAmounts.itbis, addedTaxes(noteAmounts.taxes))
  const toBalance = noteAmounts.kind === 'CREDIT' ? (toCents(total) < toCents(part.balance) ? total : part.balance)
    : part.paymentCondition === 'CREDIT' ? total : '0.00'
  const balance = noteAmounts.kind === 'CREDIT' ? subtractMoney(part.balance, toBalance) : addMoney(part.balance, toBalance)
  const over = subtractMoney(total, toBalance)
  // The supplier returns at most what they received: what was withheld did not reach them.
  return { total, balance, settled: noteAmounts.kind === 'CREDIT' ? refundableAmount(over, subtractMoney(netTotal(part), part.balance), part) : over }
}

export type NoteContext = {
  purchase: PurchaseBalance & Pick<PurchaseDetail, 'itbis' | 'taxes' | 'documentDate'>
  data: Pick<SupplierNotes, 'notes' | 'returnable'>
  quantityDecimals: number
  today: string
}

export const supplierNoteSchema = ({ purchase: part, data, quantityDecimals, today }: NoteContext) => z.object({
  kind: z.enum(NOTE_KINDS, { error: REQUIRED }),
  ncf: z.string().trim().toUpperCase(),
  noteDate: z.string(),
  reason: z.string().trim().min(1, REQUIRED).max(REASON_MAX, maxLengthMessage(REASON_MAX)),
  goodsAmount: moneyField(),
  servicesAmount: moneyField(),
  itbis: moneyField(),
  taxes: z.object(addedTaxesShape),
  returned: z.record(z.string(), z.string()),
  returnedSerials: z.record(z.string(), z.array(z.string())),
  ...cashPaymentShape,
}).superRefine((values, context) => {
  const fail = (path: string | string[], message: string) => context.addIssue({ code: 'custom', path: [path].flat(), message })
  if (values.ncf === '') fail('ncf', REQUIRED)
  else if (!NCF[values.kind].test(values.ncf)) fail('ncf', NCF_MESSAGES[values.kind])

  if (!isIsoDate(values.noteDate)) fail('noteDate', DATE_MESSAGE)
  else if (values.noteDate < part.documentDate) fail('noteDate', DUE_BEFORE_DOCUMENT)
  else if (values.noteDate > today) fail('noteDate', DATE_IN_FUTURE)

  const net = toCents(values.goodsAmount) + toCents(values.servicesAmount)
  const taxes = addedTaxesOf(values.taxes)
  const { total, settled } = notePreview(part, { ...values, taxes })
  /** What the purchase has with its earlier notes. */
  const remainingAmount = (of: (from: Pick<PurchaseDetail, 'itbis'> & { taxes: AddedTaxes }) => string) =>
    data.notes.reduce((sum, note) => sum + (note.kind === 'DEBIT' ? toCents(of(note)) : -toCents(of(note))), toCents(of(part)))
  const itbisLeft = remainingAmount((from) => from.itbis)
  if (net === 0n) fail('goodsAmount', AMOUNT_POSITIVE)
  else if (values.kind === 'CREDIT' && toCents(total) > toCents(netTotal(part))) {
    fail(toCents(values.goodsAmount) > 0n ? 'goodsAmount' : 'servicesAmount', overTotal(netTotal(part)))
  } else if (toCents(values.itbis) > percentOf(net, '18') + ITBIS_TOLERANCE) fail('itbis', ITBIS_OVER_RATE)
  else if (values.kind === 'CREDIT') {
    if (toCents(values.itbis) > itbisLeft) fail('itbis', overItbis(fromCents(itbisLeft)))
    for (const { name } of ADDED_TAXES) {
      const taxLeft = remainingAmount((from) => from.taxes[name])
      if (toCents(taxes[name]) > taxLeft) fail(['taxes', name], overTax(fromCents(taxLeft)))
    }
  }

  if (values.kind === 'CREDIT') {
    for (const { productId, quantity: left } of data.returnable) {
      const text = values.returned[productId]?.trim() ?? ''
      const value = text === '' ? '0' : normalizeQuantity(text)
      const decimals = Math.max(quantityDecimals, quantityScale(left))
      const problem = value === null ? QUANTITY_MESSAGE
        : quantityScale(value) > decimals ? decimalsMessage(decimals)
          : compareQuantities(value, left) > 0 ? overReceived(left) : null
      if (problem) fail(['returned', productId], problem)
    }
  }

  if (toCents(settled) > 0n) {
    if (values.paymentAccount === '') fail('paymentAccount', REQUIRED)
    if (METHODS_WITH_REFERENCE.includes(values.paymentMethod) && values.paymentReference === '') fail('paymentReference', REFERENCE_REQUIRED)
  }
})

/** Validated form → body of the `POST`. What is hidden (return, money) is not sent. */
export function toSupplierNoteRequest(
  supplierNoteFormValues: SupplierNoteFormValues, purchase: PurchaseBalance, returnable: readonly Pick<ReceptionLine, 'productId'>[], purchaseVersion: number,
): CreateSupplierNoteRequest {
  const returned = supplierNoteFormValues.kind !== 'CREDIT' ? [] : returnable.flatMap(({ productId }) => {
    const quantity = normalizeQuantity(supplierNoteFormValues.returned[productId] ?? '')
    return quantity === null || quantity === '0' ? [] : [{ productId, quantity, ...(supplierNoteFormValues.returnedSerials[productId]?.length && { serials: supplierNoteFormValues.returnedSerials[productId] }) }]
  })
  const { kind, ncf, noteDate, reason, goodsAmount, servicesAmount, itbis } = supplierNoteFormValues
  const taxes = addedTaxesOf(supplierNoteFormValues.taxes)
  return {
    kind, ncf, noteDate, reason, goodsAmount, servicesAmount, itbis, purchaseVersion,
    ...(hasAddedTaxes(taxes) ? { taxes } : {}),
    ...(returned.length > 0 ? { returned } : {}),
    ...(toCents(notePreview(purchase, { ...supplierNoteFormValues, taxes }).settled) > 0n ? {
      paymentMethod: supplierNoteFormValues.paymentMethod, paymentAccount: supplierNoteFormValues.paymentAccount,
      ...(takesReference(supplierNoteFormValues.paymentMethod) && supplierNoteFormValues.paymentReference ? { paymentReference: supplierNoteFormValues.paymentReference } : {}),
    } : {}),
  }
}
