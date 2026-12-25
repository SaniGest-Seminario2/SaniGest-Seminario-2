import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { AMOUNT_POSITIVE, DATE_IN_FUTURE, DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { fromCents, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, type LedgerPaymentFields, type PaymentMethod } from './types'

/** Reglas comunes del cobro y del pago a proveedores; los textos que cambian los pone cada módulo. */

export const REFERENCE_MAX = 50
export const NOTES_MAX = 500

export { AMOUNT_POSITIVE, DATE_IN_FUTURE }
/** Mismo texto que el 400 del servidor (`amount: Supera el saldo pendiente`). */
export const AMOUNT_OVER_BALANCE = 'Supera el saldo pendiente'
export const REFERENCE_REQUIRED = 'Es obligatoria con transferencia o cheque'

export type PaymentFormValues = {
  /** Normalizado (`"1234.50"`) o vacío. */
  amount: string
  paymentDate: string
  method: PaymentMethod
  /** Id de la cuenta, o vacío. */
  account: string
  reference: string
  notes: string
}

/** Lo que el pago necesita saber del documento y del día: el saldo, la fecha mínima y hoy (`AAAA-MM-DD`). */
export type LedgerPaymentContext = { balance: string; minDate: string; today: string }
/** Textos propios de cada módulo. */
export type LedgerPaymentMessages = { amountRequired: string; dateBeforeMin: string }

/** Reglas del contrato, compartidas por el formulario y los mocks. */
export const ledgerPaymentSchema = ({ balance, minDate, today }: LedgerPaymentContext, messages: LedgerPaymentMessages) => z.object({
  amount: z.string(),
  paymentDate: z.string(),
  method: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  account: z.string().min(1, REQUIRED),
  reference: z.string().trim().max(REFERENCE_MAX, maxLengthMessage(REFERENCE_MAX)),
  notes: z.string().trim().max(NOTES_MAX, maxLengthMessage(NOTES_MAX)),
}).superRefine((v, ctx) => {
  const fail = (path: string, message: string) => ctx.addIssue({ code: 'custom', path: [path], message })
  if (v.amount === '') fail('amount', messages.amountRequired)
  else if (!NORMALIZED_MONEY.test(v.amount)) fail('amount', 'Debe ser un monto válido con 2 decimales')
  else if (toCents(v.amount) <= 0n) fail('amount', AMOUNT_POSITIVE)
  else if (toCents(v.amount) > toCents(balance)) fail('amount', AMOUNT_OVER_BALANCE)

  if (!isIsoDate(v.paymentDate)) fail('paymentDate', DATE_MESSAGE)
  else if (v.paymentDate < minDate) fail('paymentDate', messages.dateBeforeMin)
  else if (v.paymentDate > today) fail('paymentDate', DATE_IN_FUTURE)

  if (METHODS_WITH_REFERENCE.includes(v.method) && v.reference.trim() === '') fail('reference', REFERENCE_REQUIRED)
})

export type PaymentFormOutput = z.output<ReturnType<typeof ledgerPaymentSchema>>

export const paymentFormDefaults = ({ balance, today }: { balance: string; today: string }): PaymentFormValues => ({
  amount: balance, paymentDate: today, method: 'CASH', account: '', reference: '', notes: '',
})

/** Formulario validado → campos del `POST` (sin la versión): la referencia y las notas vacías van `null`. */
export function toLedgerPaymentFields(values: PaymentFormOutput): LedgerPaymentFields {
  return {
    amount: values.amount, paymentDate: values.paymentDate, method: values.method, account: values.account,
    reference: values.reference || null,
    notes: values.notes || null,
  }
}

/** Saldo después del pago, exacto en centavos. `null` si el monto aún no es válido. */
export function balanceAfter(balance: string, amount: string): { value: string; negative: boolean } | null {
  if (!NORMALIZED_MONEY.test(amount)) return null
  const cents = toCents(balance) - toCents(amount)
  return { value: fromCents(cents), negative: cents < 0n }
}

export const PAYMENT_FORM_FIELDS = ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes'] as const satisfies readonly Path<PaymentFormValues>[]
