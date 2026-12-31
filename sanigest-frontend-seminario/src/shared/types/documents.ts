import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const doc = translator('documents')

/** What the invoices, purchases, payments and reports have in common: none of those modules owns it. */

/** Accounts receivable moves it; `null` in drafts, which create no receivable. */
export type PaymentStatus = NonNullable<Schemas['InvoiceBody']['paymentStatus']>
export const PAYMENT_STATUSES = ['PAID', 'PENDING', 'PARTIAL'] as const satisfies readonly PaymentStatus[]
export const PAYMENT_STATUS_LABELS: Readonly<Record<PaymentStatus, string>> = {
  PAID: doc('paymentStatus_PAID'), PENDING: doc('paymentStatus_PENDING'), PARTIAL: doc('paymentStatus_PARTIAL'),
}
/** A fully credited invoice. */
export const ANNULLED_LABEL = doc('annulled')
export type PaymentCondition = Schemas['InvoiceBody']['paymentCondition']
export const PAYMENT_CONDITIONS = ['CASH', 'CREDIT'] as const satisfies readonly PaymentCondition[]
export const PAYMENT_CONDITION_LABELS: Readonly<Record<PaymentCondition, string>> = {
  CASH: doc('condition_CASH'), CREDIT: doc('condition_CREDIT'),
}
export type ReceiptType = Schemas['InvoiceBody']['receiptType']
export const RECEIPT_TYPES = ['CONSUMIDOR_FINAL', 'CREDITO_FISCAL', 'REGIMEN_ESPECIAL', 'GUBERNAMENTAL'] as const satisfies readonly ReceiptType[]
export const RECEIPT_TYPE_LABELS: Readonly<Record<ReceiptType, string>> = {
  CONSUMIDOR_FINAL: doc('receiptType_CONSUMIDOR_FINAL'), CREDITO_FISCAL: doc('receiptType_CREDITO_FISCAL'),
  REGIMEN_ESPECIAL: doc('receiptType_REGIMEN_ESPECIAL'), GUBERNAMENTAL: doc('receiptType_GUBERNAMENTAL'),
}
/** NCF series of each receipt (the DGII's Norma General 06-2018). */
export const NCF_SERIES: Readonly<Record<ReceiptType, string>> = {
  CREDITO_FISCAL: 'B01', CONSUMIDOR_FINAL: 'B02', REGIMEN_ESPECIAL: 'B14', GUBERNAMENTAL: 'B15',
}

export type PurchaseType = Schemas['PurchaseBody']['type']
export const PURCHASE_TYPES = ['PURCHASE', 'EXPENSE', 'ASSET'] as const satisfies readonly PurchaseType[]

/** ITBIS in %: the rates the DGII accepts. */
export type TaxRate = Schemas['ProductDetailBody']['taxRate']
export const TAX_RATES = ['18.00', '16.00', '0.00'] as const satisfies readonly TaxRate[]
