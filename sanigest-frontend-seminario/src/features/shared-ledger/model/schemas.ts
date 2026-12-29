import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, takesReference, type LedgerPaymentFields, type PaymentMethod } from './types'
import {
  overBase, toWithholding, WITHHOLDING_FIELDS, withholdingDefaults, withholdingIssues, withholdingShape, type Bases, type WithholdingValues,
} from './withholding'

const doc = translator('documents')

/** Reglas comunes del cobro y del pago a proveedores; los textos que cambian los pone cada módulo. */

export const REFERENCE_MAX = 50
export const NOTES_MAX = 500

export { AMOUNT_POSITIVE, DATE_IN_FUTURE }
/** Mismo texto que el 400 del servidor (`amount: Supera el saldo pendiente`). */
export const AMOUNT_OVER_BALANCE = 'Supera el saldo pendiente'
export const REFERENCE_REQUIRED = doc('referenceRequired')

export const WITHHELD_REQUIRED = 'Escribe lo que retuvo el cliente'
export const WITHHELD_OVER_AMOUNT = 'Lo retenido no puede superar el monto del cobro'

export type PaymentFormValues = WithholdingValues & {
  /** Normalizado (`"1234.50"`) o vacío. */
  amount: string
  paymentDate: string
  method: PaymentMethod
  /** Id de la cuenta, o vacío. */
  account: string
  reference: string
  notes: string
  /** Lo que retuvo el cliente; solo cuentan en un cobro con `withholds`. */
  isrWithheld: string
  itbisWithheld: string
}

/** Quién retiene: el cliente en un cobro (se escribe el importe) o la empresa en un pago (se elige concepto y base). */
export type WithholdingLimits = Bases & { by: 'customer' | 'company' }
/** Lo que el pago necesita saber del documento y del día: el saldo, la fecha mínima y hoy (`AAAA-MM-DD`). */
export type LedgerPaymentContext = { balance: string; minDate: string; today: string; withholding: WithholdingLimits }
/** Textos propios de cada módulo. */
export type LedgerPaymentMessages = { amountRequired: string; dateBeforeMin: string }

type WithheldByCustomer = Pick<PaymentFormValues, 'withholds' | 'isrWithheld' | 'itbisWithheld'>
export const withheldByCustomer = (v: WithheldByCustomer) => (v.withholds ? addMoney(v.isrWithheld, v.itbisWithheld) : '0.00')
/** El cliente entregó solo la constancia: el cobro no lleva método ni cuenta. */
export const isOnlyWithheld = (v: WithheldByCustomer & { amount: string }) =>
  toCents(v.amount) > 0n && toCents(withheldByCustomer(v)) === toCents(v.amount)

/** Reglas del contrato, compartidas por el formulario y los mocks. */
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
}).superRefine((v, ctx) => {
  const fail = (path: string, message: string) => ctx.addIssue({ code: 'custom', path: path.split('.'), message })
  if (v.amount === '') fail('amount', messages.amountRequired)
  else if (!NORMALIZED_MONEY.test(v.amount)) fail('amount', 'Debe ser un monto válido con 2 decimales')
  else if (toCents(v.amount) <= 0n) fail('amount', AMOUNT_POSITIVE)
  else if (toCents(v.amount) > toCents(balance)) fail('amount', AMOUNT_OVER_BALANCE)

  if (!isIsoDate(v.paymentDate)) fail('paymentDate', DATE_MESSAGE)
  else if (v.paymentDate < minDate) fail('paymentDate', messages.dateBeforeMin)
  else if (v.paymentDate > today) fail('paymentDate', DATE_IN_FUTURE)

  if (limits.by === 'company') withholdingIssues(v, limits).forEach(({ path, message }) => fail(path, message))
  else if (v.withholds) {
    const withheld = toCents(withheldByCustomer(v))
    if (withheld === 0n) fail('isrWithheld', WITHHELD_REQUIRED)
    else if (toCents(v.amount) > 0n && withheld > toCents(v.amount)) fail('isrWithheld', WITHHELD_OVER_AMOUNT)
    else if (toCents(v.isrWithheld) > toCents(limits.isr)) fail('isrWithheld', overBase(limits.isr))
    if (toCents(v.itbisWithheld) > toCents(limits.itbis)) fail('itbisWithheld', overBase(limits.itbis))
  }

  if (isOnlyWithheld(v)) return
  if (v.account === '') fail('account', REQUIRED)
  if (METHODS_WITH_REFERENCE.includes(v.method) && v.reference.trim() === '') fail('reference', REFERENCE_REQUIRED)
})

export type PaymentFormOutput = z.output<ReturnType<typeof ledgerPaymentSchema>>

export const paymentFormDefaults = ({ balance, today }: { balance: string; today: string }): PaymentFormValues => ({
  amount: balance, paymentDate: today, method: 'CASH', account: '', reference: '', notes: '', isrWithheld: '0.00', itbisWithheld: '0.00',
  ...withholdingDefaults(),
})

/** Formulario validado → campos del `POST` (sin la versión): la referencia y las notas vacías van `null`. */
export function toLedgerPaymentFields(values: PaymentFormOutput): LedgerPaymentFields {
  const withholding = toWithholding(values)
  const onlyWithheld = isOnlyWithheld(values)
  return {
    amount: values.amount, paymentDate: values.paymentDate,
    ...(onlyWithheld ? {} : { method: values.method, account: values.account }),
    // Solo con la constancia, la referencia es su número.
    reference: ((onlyWithheld || takesReference(values.method)) && values.reference) || null,
    notes: values.notes || null,
    ...(toCents(withheldByCustomer(values)) > 0n ? { isrWithheld: values.isrWithheld || '0.00', itbisWithheld: values.itbisWithheld || '0.00' } : {}),
    ...(withholding ? { withholding } : {}),
  }
}

/** El dinero que entra con el cobro: el monto menos lo que retuvo el cliente. */
export const receivedOf = (v: WithheldByCustomer & { amount: string }) => subtractMoney(v.amount, withheldByCustomer(v))

/** Saldo después del pago, exacto en centavos. `null` si el monto aún no es válido. */
export function balanceAfter(balance: string, amount: string): { value: string; negative: boolean } | null {
  if (!NORMALIZED_MONEY.test(amount)) return null
  const cents = toCents(balance) - toCents(amount)
  return { value: fromCents(cents), negative: cents < 0n }
}

export const PAYMENT_FORM_FIELDS = ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes',
  'isrWithheld', 'itbisWithheld', ...WITHHOLDING_FIELDS] as const satisfies readonly Path<PaymentFormValues>[]
