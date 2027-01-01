import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/lib/businessDate'
import { translator } from '@/shared/i18n'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, takesReference, type LedgerPaymentFields, type PaymentMethod } from '@/types/sharedLedger'
import {
  overBase, toWithholding, WITHHOLDING_FIELDS, withholdingDefaults, withholdingIssues, withholdingShape, type WithholdingBases, type WithholdingValues,
} from '@/services/shared-ledger/withholding'

const t = translator('ledger')
const doc = translator('documents')

/** Common rules of the collection and the supplier payment; each module sets the texts that change. */

export const REFERENCE_MAX = 50
export const NOTES_MAX = 500

export { AMOUNT_POSITIVE, DATE_IN_FUTURE }
/** Same text as the server's 400 (`amount: Supera el saldo pendiente`). */
export const AMOUNT_OVER_BALANCE = t('overBalance')
export const REFERENCE_REQUIRED = doc('referenceRequired')

export const WITHHELD_REQUIRED = t('withheldRequired')
export const WITHHELD_OVER_AMOUNT = t('withheldOverAmount')

export type PaymentFormValues = WithholdingValues & {
  /** Normalized (`"1234.50"`) or empty. */
  amount: string
  paymentDate: string
  method: PaymentMethod
  /** Id of the account, or empty. */
  account: string
  reference: string
  notes: string
  /** What the customer withheld; it only counts in a collection with `withholds`. */
  isrWithheld: string
  itbisWithheld: string
}

/** Who withholds: the customer in a collection (the amount is typed) or the company in a payment (concept and base are chosen). */
export type WithholdingLimits = WithholdingBases & { by: 'customer' | 'company' }
/** What the payment needs to know about the document and the day: the balance, the minimum date and today (`YYYY-MM-DD`). */
export type LedgerPaymentContext = { balance: string; minDate: string; today: string; withholding: WithholdingLimits }
/** Each module's own texts. */
export type LedgerPaymentMessages = { amountRequired: string; dateBeforeMin: string }

type WithheldByCustomer = Pick<PaymentFormValues, 'withholds' | 'isrWithheld' | 'itbisWithheld'>
export const withheldByCustomer = (withheldByCustomer: WithheldByCustomer) => (withheldByCustomer.withholds ? addMoney(withheldByCustomer.isrWithheld, withheldByCustomer.itbisWithheld) : '0.00')
/** The customer handed over only the certificate: the collection carries no method or account. */
export const isOnlyWithheld = (values: WithheldByCustomer & { amount: string }) =>
  toCents(values.amount) > 0n && toCents(withheldByCustomer(values)) === toCents(values.amount)

/** Contract rules, shared by the form and the mocks. */
export const ledgerPaymentSchema = ({ balance, minDate, today, withholding: limits }: LedgerPaymentContext, messages: LedgerPaymentMessages) => z.object({
  amount: z.string(),
  paymentDate: z.string(),
  method: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  account: z.string(),
  reference: z.string().trim().max(REFERENCE_MAX, maxLengthMessage(REFERENCE_MAX)),
  notes: z.string().trim().max(NOTES_MAX, maxLengthMessage(NOTES_MAX)),
  isrWithheld: z.string(),
  itbisWithheld: z.string(),
  ...withholdingShape,
}).superRefine((values, context) => {
  const addProblem = (path: string, message: string) => context.addIssue({ code: 'custom', path: path.split('.'), message })
  if (values.amount === '') addProblem('amount', messages.amountRequired)
  else if (!NORMALIZED_MONEY.test(values.amount)) addProblem('amount', t('invalidAmount'))
  else if (toCents(values.amount) <= 0n) addProblem('amount', AMOUNT_POSITIVE)
  else if (toCents(values.amount) > toCents(balance)) addProblem('amount', AMOUNT_OVER_BALANCE)

  if (!isIsoDate(values.paymentDate)) addProblem('paymentDate', DATE_MESSAGE)
  else if (values.paymentDate < minDate) addProblem('paymentDate', messages.dateBeforeMin)
  else if (values.paymentDate > today) addProblem('paymentDate', DATE_IN_FUTURE)

  if (limits.by === 'company') withholdingIssues(values, limits).forEach(({ path, message }) => addProblem(path, message))
  else if (values.withholds) {
    const withheld = toCents(withheldByCustomer(values))
    if (withheld === 0n) addProblem('isrWithheld', WITHHELD_REQUIRED)
    else if (toCents(values.amount) > 0n && withheld > toCents(values.amount)) addProblem('isrWithheld', WITHHELD_OVER_AMOUNT)
    else if (toCents(values.isrWithheld) > toCents(limits.isr)) addProblem('isrWithheld', overBase(limits.isr))
    if (toCents(values.itbisWithheld) > toCents(limits.itbis)) addProblem('itbisWithheld', overBase(limits.itbis))
  }

  if (isOnlyWithheld(values)) return
  if (values.account === '') addProblem('account', REQUIRED)
  if (METHODS_WITH_REFERENCE.includes(values.method) && values.reference.trim() === '') addProblem('reference', REFERENCE_REQUIRED)
})

export type PaymentFormOutput = z.output<ReturnType<typeof ledgerPaymentSchema>>

export const paymentFormDefaults = ({ balance, today }: { balance: string; today: string }): PaymentFormValues => ({
  amount: balance, paymentDate: today, method: 'CASH', account: '', reference: '', notes: '', isrWithheld: '0.00', itbisWithheld: '0.00',
  ...withholdingDefaults(),
})

/** Validated form → fields of the `POST` (without the version): empty reference and notes go as `null`. */
export function toLedgerPaymentFields(values: PaymentFormOutput): LedgerPaymentFields {
  const withholding = toWithholding(values)
  const onlyWithheld = isOnlyWithheld(values)
  return {
    amount: values.amount, paymentDate: values.paymentDate,
    ...(onlyWithheld ? {} : { method: values.method, account: values.account }),
    // With only the certificate, the reference is its number.
    reference: ((onlyWithheld || takesReference(values.method)) && values.reference) || null,
    notes: values.notes || null,
    ...(toCents(withheldByCustomer(values)) > 0n ? { isrWithheld: values.isrWithheld || '0.00', itbisWithheld: values.itbisWithheld || '0.00' } : {}),
    ...(withholding ? { withholding } : {}),
  }
}

/** The money that comes in with the collection: the amount minus what the customer withheld. */
export const receivedOf = (values: WithheldByCustomer & { amount: string }) => subtractMoney(values.amount, withheldByCustomer(values))

/** Balance after the payment, exact in cents. `null` if the amount is not valid yet. */
export function balanceAfter(balance: string, amount: string): { value: string; negative: boolean } | null {
  if (!NORMALIZED_MONEY.test(amount)) return null
  const cents = toCents(balance) - toCents(amount)
  return { value: fromCents(cents), negative: cents < 0n }
}

export const PAYMENT_FORM_FIELDS = ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes',
  'isrWithheld', 'itbisWithheld', ...WITHHOLDING_FIELDS] as const satisfies readonly Path<PaymentFormValues>[]
