import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('reports')

/** Forms 607 and 608 of a month (the backend's docs/tax-report-607-608.md). Only traditional receipts. */

/** How it was collected, with ITBIS, tip and other taxes. */
export type PaymentForms = Schemas['Report607Body.PaymentForms']
export type Row607 = Schemas['Report607Body.Row']
export type Problem607 = Row607['problems'][number]
export type Report607 = Schemas['Report607Body']

export type Range608 = Schemas['Report608Body.Range']
export type Report608 = Schemas['Report608Body']

export const PROBLEM_607_LABELS: Readonly<Record<Problem607, string>> = {
  TAX_ID: t('problem607_TAX_ID'), AMOUNT: t('problem607_AMOUNT'),
  MODIFIED_NCF: t('problem607_MODIFIED_NCF'),
}

/** The ones that have an amount: `Efectivo 1,180.00 · Tarjeta 500.00`. */
export const PAYMENT_FORM_LABELS: Readonly<Record<keyof PaymentForms, string>> = {
  cash: t('form607_cash'), transfer: t('form607_transfer'), card: t('form607_card'), credit: t('form607_credit'),
}
export const usedPaymentForms = (forms: PaymentForms) =>
  (Object.keys(PAYMENT_FORM_LABELS) as (keyof PaymentForms)[]).filter((form) => Number(forms[form]) !== 0)
