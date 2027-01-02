import {
  ledgerPaymentSchema, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput,
} from './sharedLedger'
import type { WithholdingBases } from '@/services/shared-ledger/withholding'
import { translator } from '@/shared/i18n'
import type { CreatePaymentRequest } from '@/types/receivables'

const t = translator('receivables')

/** Rules of the collection: the common ones of `schemas/sharedLedger.ts`, with the invoice's texts and version. */

export {
  AMOUNT_OVER_BALANCE, AMOUNT_POSITIVE, balanceAfter, DATE_IN_FUTURE, NOTES_MAX, PAYMENT_FORM_FIELDS, paymentFormDefaults,
  REFERENCE_MAX, REFERENCE_REQUIRED, type PaymentFormOutput, type PaymentFormValues,
} from './sharedLedger'

export const AMOUNT_REQUIRED = t('amountRequired')
export const DATE_BEFORE_ISSUE = t('dateBeforeIssue')
export const RECEIVABLE_PAYMENT_MESSAGES: LedgerPaymentMessages = { amountRequired: AMOUNT_REQUIRED, dateBeforeMin: DATE_BEFORE_ISSUE }

/** What the collection needs to know about the invoice and the day: the balance, the issue date and today (`YYYY-MM-DD`). */
export type PaymentContext = { balance: string; issueDate: string; today: string; withholdable: WithholdingBases }

export const paymentSchema = ({ balance, issueDate, today, withholdable }: PaymentContext) =>
  ledgerPaymentSchema({ balance, minDate: issueDate, today, withholding: { by: 'customer', ...withholdable } }, RECEIVABLE_PAYMENT_MESSAGES)

/** Validated form → body of the `POST`: only the contract's properties; empty reference and notes go as `null`. */
export function toPaymentRequest(values: PaymentFormOutput, invoiceVersion: number): CreatePaymentRequest {
  return { ...toLedgerPaymentFields(values), invoiceVersion }
}
