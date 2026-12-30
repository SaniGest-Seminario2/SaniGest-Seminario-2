import { z } from 'zod'
import { REFERENCE_REQUIRED } from '@/features/shared-ledger/model/schemas'
import { cashPaymentShape, type CashPaymentDetail, type CashPaymentInput } from '@/features/shared-ledger/model/cashPayment'
import {
  ADDED_TAXES, addedTaxes, addedTaxesOf, addedTaxesShape, hasAddedTaxes, type AddedTaxes, type AddedTaxesFormValues,
} from '@/features/shared-ledger/model/addedTaxes'
import { METHODS_WITH_REFERENCE, takesReference, type PaymentMethod } from '@/features/shared-ledger/model/types'
import { refundable } from '@/features/shared-ledger/model/withholding'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE, decimalsMessage, moneyField, QUANTITY_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { translator, type DocumentTranslator } from '@/shared/i18n'
import { addMoney, fromCents, percentOf, subtractMoney, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { compareQuantities, formatQuantity, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import { DUE_BEFORE_DOCUMENT } from './schemas'
import type { PurchaseDetail, ReceptionLine } from './types'

const t = translator('purchases')
const doc = translator('documents')

/**
 * A supplier's credit and debit notes (the backend's docs/supplier-note-api.md). The rules are those of
 * `SupplierNotePolicy` and `SupplierNoteService`, shared by the form and the mock.
 */

export const NOTE_KINDS = ['CREDIT', 'DEBIT'] as const
export type SupplierNoteKind = (typeof NOTE_KINDS)[number]
export const NOTE_KIND_LABELS: Readonly<Record<SupplierNoteKind, string>> = { CREDIT: doc('creditNote'), DEBIT: doc('debitNote') }

export type SupplierNote = CashPaymentDetail & {
  id: string
  /** `NPR-000123`. */
  number: string
  kind: SupplierNoteKind
  ncf: string
  noteDate: string
  reason: string
  goodsAmount: string
  servicesAmount: string
  itbis: string
  /** Inside the total. 0 in the notes from before they were separated. */
  taxes: AddedTaxes
  total: string
  /** Money it moved; `"0.00"` if only the balance changed. */
  settled: string
  returned: ReceptionLine[]
  createdBy: string
  createdAt: string
}

/** `GET /companies/{companyId}/purchases/{id}/supplier-notes`. */
export type SupplierNotes = {
  purchaseId: string
  purchaseVersion: number
  notes: SupplierNote[]
  /** What was received that can still be returned; empty in expenses and assets. */
  returnable: ReceptionLine[]
}

export type CreateSupplierNoteRequest = CashPaymentInput & {
  kind: SupplierNoteKind
  ncf: string
  noteDate: string
  reason: string
  goodsAmount: string
  servicesAmount: string
  itbis: string
  taxes?: AddedTaxes
  returned?: { productId: string; quantity: string }[]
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
export function itbisRateOf(p: Pick<PurchaseDetail, 'goodsAmount' | 'servicesAmount' | 'itbis'>): NoteItbisRate {
  const itbis = toCents(p.itbis)
  if (itbis === 0n) return '0'
  return (['18', '16'] as const).find((rate) => {
    const gap = toCents(noteItbis(p.goodsAmount, p.servicesAmount, rate)) - itbis
    return gap <= 5n && gap >= -5n
  }) ?? 'OTHER'
}
export const ITBIS_OVER_RATE = t('itbisOverRate')
export const overTotal = (left: string) => t('noteOverTotal', { amount: formatMoney(left) })
export const overItbis = (left: string) => t('noteOverItbis', { amount: formatMoney(left) })
export const overTax = (left: string) => t('noteOverTax', { amount: formatMoney(left) })
export const overReceived = (left: string) => t('overReceived', { quantity: formatQuantity(left) })

/** Total of the operation with its notes. */
export const netTotal = (p: Pick<PurchaseDetail, 'total' | 'credited' | 'debited'>) => subtractMoney(addMoney(p.total, p.debited), p.credited)

/** What its notes add up to, for the purchase's record and the payable's. Without notes, nothing. */
export const noteIndicators = (p: Pick<PurchaseDetail, 'credited' | 'debited'>, d: DocumentTranslator = doc) => [
  { label: d('creditNotes'), amount: p.credited, sign: '−' }, { label: d('debitNotes'), amount: p.debited, sign: '+' },
].filter((n) => toCents(n.amount) > 0n).map(({ label, amount, sign }) => ({ label, value: `${sign}${formatMoney(amount)}` }))

type Balance = Pick<PurchaseDetail, 'balance' | 'paymentCondition' | 'total' | 'credited' | 'debited' | 'isrWithheld' | 'itbisWithheld'>
type NoteAmounts = Pick<SupplierNoteFormValues, 'kind' | 'goodsAmount' | 'servicesAmount' | 'itbis'> & { taxes: AddedTaxes }

/** What the note would do, like `Purchase.applyNote`: the server calculates it the same way. */
export function notePreview(p: Balance, v: NoteAmounts) {
  const total = addMoney(v.goodsAmount, v.servicesAmount, v.itbis, addedTaxes(v.taxes))
  const toBalance = v.kind === 'CREDIT' ? (toCents(total) < toCents(p.balance) ? total : p.balance)
    : p.paymentCondition === 'CREDIT' ? total : '0.00'
  const balance = v.kind === 'CREDIT' ? subtractMoney(p.balance, toBalance) : addMoney(p.balance, toBalance)
  const over = subtractMoney(total, toBalance)
  // The supplier returns at most what they received: what was withheld did not reach them.
  return { total, balance, settled: v.kind === 'CREDIT' ? refundable(over, subtractMoney(netTotal(p), p.balance), p) : over }
}

export type NoteContext = {
  purchase: Balance & Pick<PurchaseDetail, 'itbis' | 'taxes' | 'documentDate'>
  data: Pick<SupplierNotes, 'notes' | 'returnable'>
  quantityDecimals: number
  today: string
}

export const supplierNoteSchema = ({ purchase: p, data, quantityDecimals, today }: NoteContext) => z.object({
  kind: z.enum(NOTE_KINDS, { error: REQUIRED }),
  ncf: z.string().trim().toUpperCase(),
  noteDate: z.string(),
  reason: z.string().trim().min(1, REQUIRED).max(REASON_MAX, maxLengthMessage(REASON_MAX)),
  goodsAmount: moneyField(),
  servicesAmount: moneyField(),
  itbis: moneyField(),
  taxes: z.object(addedTaxesShape),
  returned: z.record(z.string(), z.string()),
  ...cashPaymentShape,
}).superRefine((v, ctx) => {
  const fail = (path: string | string[], message: string) => ctx.addIssue({ code: 'custom', path: [path].flat(), message })
  if (v.ncf === '') fail('ncf', REQUIRED)
  else if (!NCF[v.kind].test(v.ncf)) fail('ncf', NCF_MESSAGES[v.kind])

  if (!isIsoDate(v.noteDate)) fail('noteDate', DATE_MESSAGE)
  else if (v.noteDate < p.documentDate) fail('noteDate', DUE_BEFORE_DOCUMENT)
  else if (v.noteDate > today) fail('noteDate', DATE_IN_FUTURE)

  const net = toCents(v.goodsAmount) + toCents(v.servicesAmount)
  const taxes = addedTaxesOf(v.taxes)
  const { total, settled } = notePreview(p, { ...v, taxes })
  /** What the purchase has with its earlier notes. */
  const left = (of: (from: Pick<PurchaseDetail, 'itbis'> & { taxes: AddedTaxes }) => string) =>
    data.notes.reduce((sum, n) => sum + (n.kind === 'DEBIT' ? toCents(of(n)) : -toCents(of(n))), toCents(of(p)))
  const itbisLeft = left((from) => from.itbis)
  if (net === 0n) fail('goodsAmount', AMOUNT_POSITIVE)
  else if (v.kind === 'CREDIT' && toCents(total) > toCents(netTotal(p))) {
    fail(toCents(v.goodsAmount) > 0n ? 'goodsAmount' : 'servicesAmount', overTotal(netTotal(p)))
  } else if (toCents(v.itbis) > percentOf(net, '18') + ITBIS_TOLERANCE) fail('itbis', ITBIS_OVER_RATE)
  else if (v.kind === 'CREDIT') {
    if (toCents(v.itbis) > itbisLeft) fail('itbis', overItbis(fromCents(itbisLeft)))
    for (const { name } of ADDED_TAXES) {
      const taxLeft = left((from) => from.taxes[name])
      if (toCents(taxes[name]) > taxLeft) fail(['taxes', name], overTax(fromCents(taxLeft)))
    }
  }

  if (v.kind === 'CREDIT') {
    for (const { productId, quantity: left } of data.returnable) {
      const text = v.returned[productId]?.trim() ?? ''
      const value = text === '' ? '0' : normalizeQuantity(text)
      const decimals = Math.max(quantityDecimals, quantityScale(left))
      const problem = value === null ? QUANTITY_MESSAGE
        : quantityScale(value) > decimals ? decimalsMessage(decimals)
          : compareQuantities(value, left) > 0 ? overReceived(left) : null
      if (problem) fail(['returned', productId], problem)
    }
  }

  if (toCents(settled) > 0n) {
    if (v.paymentAccount === '') fail('paymentAccount', REQUIRED)
    if (METHODS_WITH_REFERENCE.includes(v.paymentMethod) && v.paymentReference === '') fail('paymentReference', REFERENCE_REQUIRED)
  }
})

/** Validated form → body of the `POST`. What is hidden (return, money) is not sent. */
export function toSupplierNoteRequest(
  v: SupplierNoteFormValues, purchase: Balance, returnable: readonly ReceptionLine[], purchaseVersion: number,
): CreateSupplierNoteRequest {
  const returned = v.kind !== 'CREDIT' ? [] : returnable.flatMap(({ productId }) => {
    const quantity = normalizeQuantity(v.returned[productId] ?? '')
    return quantity === null || quantity === '0' ? [] : [{ productId, quantity }]
  })
  const { kind, ncf, noteDate, reason, goodsAmount, servicesAmount, itbis } = v
  const taxes = addedTaxesOf(v.taxes)
  return {
    kind, ncf, noteDate, reason, goodsAmount, servicesAmount, itbis, purchaseVersion,
    ...(hasAddedTaxes(taxes) ? { taxes } : {}),
    ...(returned.length > 0 ? { returned } : {}),
    ...(toCents(notePreview(purchase, { ...v, taxes }).settled) > 0n ? {
      paymentMethod: v.paymentMethod, paymentAccount: v.paymentAccount,
      ...(takesReference(v.paymentMethod) && v.paymentReference ? { paymentReference: v.paymentReference } : {}),
    } : {}),
  }
}
