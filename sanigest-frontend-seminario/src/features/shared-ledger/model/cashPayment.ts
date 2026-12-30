import { z } from 'zod'
import type { Schemas } from '@/shared/api'
import { optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { REFERENCE_MAX, REFERENCE_REQUIRED } from './schemas'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, takesReference, type PaymentMethod } from './types'

const doc = translator('documents')

/**
 * Payment method and account of a sale or purchase paid on the spot. They are required when issuing or registering;
 * a draft can leave them for later. With credit they are not sent: the money moves with the collections or the
 * payments.
 */

export type CashPaymentValues = {
  paymentMethod: PaymentMethod
  /** Id of the account, or empty. */
  paymentAccount: string
  paymentReference: string
}
/** As they travel in the body: only what has a value. */
export type CashPaymentInput = { paymentMethod?: PaymentMethod; paymentAccount?: string; paymentReference?: string }
/** In the responses. `null` with credit, in an incomplete draft and in what is from before they were requested. */
export type CashPaymentDetail = Pick<Schemas['InvoiceBody'], 'paymentMethod' | 'paymentAccount' | 'paymentReference'>

export const CASH_PAYMENT_FIELDS = ['paymentMethod', 'paymentAccount', 'paymentReference'] as const satisfies readonly (keyof CashPaymentValues)[]
/** Same text as the server's 400. */
export const ONLY_CASH = doc('onlyCash')

export const cashPaymentShape = {
  paymentMethod: z.enum(PAYMENT_METHODS, { error: REQUIRED }),
  paymentAccount: z.string(),
  paymentReference: optionalText(REFERENCE_MAX),
}

export const cashPaymentValues = (detail?: CashPaymentDetail): CashPaymentValues => ({
  paymentMethod: detail?.paymentMethod ?? 'CASH', paymentAccount: detail?.paymentAccount ?? '', paymentReference: detail?.paymentReference ?? '',
})

type WithCondition = CashPaymentValues & { paymentCondition: 'CASH' | 'CREDIT' }

/** What is missing to issue or register in cash. */
export function cashPaymentIssues(values: WithCondition): { path: keyof CashPaymentValues; message: string }[] {
  if (values.paymentCondition !== 'CASH') return []
  const issues: { path: keyof CashPaymentValues; message: string }[] = []
  if (values.paymentAccount === '') issues.push({ path: 'paymentAccount', message: REQUIRED })
  if (METHODS_WITH_REFERENCE.includes(values.paymentMethod) && values.paymentReference.trim() === '') {
    issues.push({ path: 'paymentReference', message: REFERENCE_REQUIRED })
  }
  return issues
}

export function toCashPayment(values: WithCondition): CashPaymentInput {
  if (values.paymentCondition !== 'CASH') return {}
  return {
    paymentMethod: values.paymentMethod,
    ...(values.paymentAccount ? { paymentAccount: values.paymentAccount } : {}),
    ...(takesReference(values.paymentMethod) && values.paymentReference ? { paymentReference: values.paymentReference } : {}),
  }
}
