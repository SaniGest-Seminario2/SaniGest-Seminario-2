import type { IncomeType } from '@/features/invoices/model/types'
import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { FiscalSeries, VoidType } from '@/features/fiscal-sequences/types'
import { translator } from '@/shared/i18n'

const t = translator('reports')

/** Forms 607 and 608 of a month (the backend's docs/tax-report-607-608.md). Only traditional receipts. */

/** How it was collected, with ITBIS, tip and other taxes. */
export type PaymentForms = { cash: string; transfer: string; card: string; credit: string }
export type Row607 = {
  /** Invoice of the month, note of the month, or invoice of another month that is resent because of what the customer withheld. */
  kind: 'INVOICE' | 'CREDIT_NOTE' | 'WITHHOLDING'
  invoiceId: string
  /** Of the invoice or of the note. */
  number: string
  customerId: string
  customerName: string
  taxId: string | null
  ncf: string
  modifiedNcf: string | null
  issueDate: string
  withheldOn: string | null
  /** In a note, that of its invoice. */
  incomeType: IncomeType
  /** Without ITBIS. */
  amount: string
  itbis: string
  itbisWithheld: string
  isrWithheld: string
  taxes: AddedTaxes
  paymentForms: PaymentForms
  problems: Problem607[]
}
export type Problem607 = 'TAX_ID' | 'AMOUNT' | 'MODIFIED_NCF'
export type Report607 = {
  month: string
  /** The company's; `null` if it is missing or not valid. */
  taxId: string | null
  rows: Row607[]
  totals: { invoiced: string; itbis: string; itbisWithheld: string; isrWithheld: string; taxes: AddedTaxes }
  /** Consumer invoices under RD$250,000: they do not go in the file. */
  consumer: { count: number; amount: string; itbis: string; taxes: AddedTaxes; paymentForms: PaymentForms }
  /** e-CFs of the month: the DGII already has them. */
  electronic: number
  drafts: number
  /** Everything customers withheld in the month, e-CFs included. */
  withheld: { itbis: string; isr: string }
}

export type Range608 = {
  id: string
  series: FiscalSeries
  from: number
  to: number
  voidedOn: string
  /** `null` in the voided ones from before it was requested: they do not go in the file. */
  dgiiType: VoidType | null
  reason: string
}
export type Report608 = {
  month: string
  taxId: string | null
  ranges: Range608[]
  /** Lines of the file: one per number. */
  records: number
}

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
