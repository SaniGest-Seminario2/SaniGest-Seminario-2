import {
  ledgerPaymentSchema, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput,
} from '@/features/shared-ledger/model/schemas'
import type { CreateSupplierPaymentRequest } from './types'

/** Reglas del pago a proveedores: las comunes de `features/shared-ledger`, con los textos y la versión de la compra. */

export const AMOUNT_REQUIRED = 'Escribe el monto del pago'
export const DATE_BEFORE_DOCUMENT = 'No puede ser anterior a la fecha del documento'
export const PAYABLE_PAYMENT_MESSAGES: LedgerPaymentMessages = { amountRequired: AMOUNT_REQUIRED, dateBeforeMin: DATE_BEFORE_DOCUMENT }

export const supplierPaymentSchema = ({ balance, documentDate, today }: { balance: string; documentDate: string; today: string }) =>
  ledgerPaymentSchema({ balance, minDate: documentDate, today }, PAYABLE_PAYMENT_MESSAGES)

export function toSupplierPaymentRequest(values: PaymentFormOutput, purchaseVersion: number): CreateSupplierPaymentRequest {
  return { ...toLedgerPaymentFields(values), purchaseVersion }
}
