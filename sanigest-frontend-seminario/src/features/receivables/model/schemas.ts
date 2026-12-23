import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { DATE_MESSAGE } from '@/shared/forms/decimalFields'
import { maxLengthMessage, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { fromCents, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, type CreatePaymentRequest, type PaymentMethod } from './types'

export const REFERENCE_MAX = 50
export const NOTES_MAX = 500

export const AMOUNT_REQUIRED = 'Escribe el monto del cobro'
export const AMOUNT_POSITIVE = 'Debe ser mayor que 0'
/** Mismo texto que el 400 del servidor (`amount: Supera el saldo pendiente`). */
export const AMOUNT_OVER_BALANCE = 'Supera el saldo pendiente'
export const DATE_BEFORE_ISSUE = 'No puede ser anterior a la emisión de la factura'
export const DATE_IN_FUTURE = 'No puede ser posterior a hoy'
export const REFERENCE_REQUIRED = 'Es obligatoria con transferencia o cheque'

export type PaymentFormValues = {
  /** Normalizado (`"1234.50"`) o vacío. */
  amount: string
  paymentDate: string
  method: PaymentMethod
  reference: string
  notes: string
}

/** Lo que el cobro necesita saber de la factura y del día: el saldo, la emisión y hoy (`AAAA-MM-DD`). */
export type PaymentContext = { balance: string; issueDate: string; today: string }

/** Reglas del contrato, compartidas por el formulario y el mock. */
export const paymentSchema = ({ balance, issueDate, today }: PaymentContext) => z.object({
  amount: z.string(),
  paymentDate: z.string(),
  method: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  reference: z.string().trim().max(REFERENCE_MAX, maxLengthMessage(REFERENCE_MAX)),
  notes: z.string().trim().max(NOTES_MAX, maxLengthMessage(NOTES_MAX)),
}).superRefine((v, ctx) => {
  const fail = (path: string, message: string) => ctx.addIssue({ code: 'custom', path: [path], message })
  if (v.amount === '') fail('amount', AMOUNT_REQUIRED)
  else if (!NORMALIZED_MONEY.test(v.amount)) fail('amount', 'Debe ser un monto válido con 2 decimales')
  else if (toCents(v.amount) <= 0n) fail('amount', AMOUNT_POSITIVE)
  else if (toCents(v.amount) > toCents(balance)) fail('amount', AMOUNT_OVER_BALANCE)

  if (!isIsoDate(v.paymentDate)) fail('paymentDate', DATE_MESSAGE)
  else if (v.paymentDate < issueDate) fail('paymentDate', DATE_BEFORE_ISSUE)
  else if (v.paymentDate > today) fail('paymentDate', DATE_IN_FUTURE)

  if (METHODS_WITH_REFERENCE.includes(v.method) && v.reference.trim() === '') fail('reference', REFERENCE_REQUIRED)
})

export type PaymentFormOutput = z.output<ReturnType<typeof paymentSchema>>

export const paymentFormDefaults = ({ balance, today }: { balance: string; today: string }): PaymentFormValues => ({
  amount: balance, paymentDate: today, method: 'CASH', reference: '', notes: '',
})

/** Formulario validado → cuerpo del `POST`. No envía la referencia ni las notas vacías. */
export function toPaymentRequest(values: PaymentFormOutput, invoiceVersion: number): CreatePaymentRequest {
  return {
    amount: values.amount, paymentDate: values.paymentDate, method: values.method,
    ...(values.reference ? { reference: values.reference } : {}),
    ...(values.notes ? { notes: values.notes } : {}),
    invoiceVersion,
  }
}

/** Saldo después del cobro, exacto en centavos. `null` si el monto aún no es válido. */
export function balanceAfter(balance: string, amount: string): { value: string; negative: boolean } | null {
  if (!NORMALIZED_MONEY.test(amount)) return null
  const cents = toCents(balance) - toCents(amount)
  return { value: fromCents(cents), negative: cents < 0n }
}

export const PAYMENT_FORM_FIELDS = ['amount', 'paymentDate', 'method', 'reference', 'notes'] as const satisfies readonly Path<PaymentFormValues>[]
