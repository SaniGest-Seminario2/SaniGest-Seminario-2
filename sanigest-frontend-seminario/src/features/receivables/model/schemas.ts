import {
  ledgerPaymentSchema, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput,
} from '@/features/shared-ledger/model/schemas'
import type { Bases } from '@/features/shared-ledger/model/withholding'
import { translator } from '@/shared/i18n'
import type { CreatePaymentRequest } from './types'

const t = translator('receivables')

/** Reglas del cobro: las comunes de `features/shared-ledger`, con los textos y la versión de la factura. */

export {
  AMOUNT_OVER_BALANCE, AMOUNT_POSITIVE, balanceAfter, DATE_IN_FUTURE, NOTES_MAX, PAYMENT_FORM_FIELDS, paymentFormDefaults,
  REFERENCE_MAX, REFERENCE_REQUIRED, type PaymentFormOutput, type PaymentFormValues,
} from '@/features/shared-ledger/model/schemas'

export const AMOUNT_REQUIRED = t('amountRequired')
export const DATE_BEFORE_ISSUE = t('dateBeforeIssue')
export const RECEIVABLE_PAYMENT_MESSAGES: LedgerPaymentMessages = { amountRequired: AMOUNT_REQUIRED, dateBeforeMin: DATE_BEFORE_ISSUE }

/** Lo que el cobro necesita saber de la factura y del día: el saldo, la emisión y hoy (`AAAA-MM-DD`). */
export type PaymentContext = { balance: string; issueDate: string; today: string; withholdable: Bases }

export const paymentSchema = ({ balance, issueDate, today, withholdable }: PaymentContext) =>
  ledgerPaymentSchema({ balance, minDate: issueDate, today, withholding: { by: 'customer', ...withholdable } }, RECEIVABLE_PAYMENT_MESSAGES)

/** Formulario validado → cuerpo del `POST`: solo las propiedades del contrato; la referencia y las notas vacías van `null`. */
export function toPaymentRequest(values: PaymentFormOutput, invoiceVersion: number): CreatePaymentRequest {
  return { ...toLedgerPaymentFields(values), invoiceVersion }
}
