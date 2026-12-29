import { z } from 'zod'
import { optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { REFERENCE_MAX, REFERENCE_REQUIRED } from './schemas'
import { METHODS_WITH_REFERENCE, PAYMENT_METHODS, takesReference, type PaymentMethod } from './types'

const doc = translator('documents')

/**
 * Medio de pago y cuenta de una venta o compra de contado. Son obligatorios al emitir o registrar; un borrador puede
 * dejarlos para después. Con crédito no se envían: el dinero se mueve con los cobros o los pagos.
 */

export type CashPaymentValues = {
  paymentMethod: PaymentMethod
  /** Id de la cuenta, o vacío. */
  paymentAccount: string
  paymentReference: string
}
/** Como viajan en el cuerpo: solo lo que tiene valor. */
export type CashPaymentInput = { paymentMethod?: PaymentMethod; paymentAccount?: string; paymentReference?: string }
/** En las respuestas. `null` con crédito, en un borrador sin completar y en lo anterior a que se pidieran. */
export type CashPaymentDetail = { paymentMethod: PaymentMethod | null; paymentAccount: string | null; paymentReference: string | null }

export const CASH_PAYMENT_FIELDS = ['paymentMethod', 'paymentAccount', 'paymentReference'] as const satisfies readonly (keyof CashPaymentValues)[]
/** Mismo texto que el 400 del servidor. */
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

/** Lo que falta para emitir o registrar de contado. */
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
