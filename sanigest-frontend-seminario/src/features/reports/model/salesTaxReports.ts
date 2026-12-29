import type { IncomeType } from '@/features/invoices/model/types'
import type { AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { FiscalSeries, VoidType } from '@/features/fiscal-sequences/types'
import { translator } from '@/shared/i18n'

const t = translator('reports')

/** Formatos 607 y 608 de un mes (docs/tax-report-607-608.md del backend). Solo comprobantes tradicionales. */

/** Cómo se cobró, con ITBIS, propina y otros impuestos. */
export type PaymentForms = { cash: string; transfer: string; card: string; credit: string }
export type Row607 = {
  /** Factura del mes, nota del mes, o factura de otro mes que se reenvía por lo que retuvo el cliente. */
  kind: 'INVOICE' | 'CREDIT_NOTE' | 'WITHHOLDING'
  invoiceId: string
  /** De la factura o de la nota. */
  number: string
  customerId: string
  customerName: string
  taxId: string | null
  ncf: string
  modifiedNcf: string | null
  issueDate: string
  withheldOn: string | null
  /** En una nota, el de su factura. */
  incomeType: IncomeType
  /** Sin ITBIS. */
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
  /** De la empresa; `null` si le falta o no es válido. */
  taxId: string | null
  rows: Row607[]
  totals: { invoiced: string; itbis: string; itbisWithheld: string; isrWithheld: string; taxes: AddedTaxes }
  /** Facturas de consumo menores de RD$250,000: no van en el archivo. */
  consumer: { count: number; amount: string; itbis: string; taxes: AddedTaxes; paymentForms: PaymentForms }
  /** e-CF del mes: la DGII ya los tiene. */
  electronic: number
  drafts: number
  /** Todo lo que retuvieron los clientes en el mes, también en e-CF. */
  withheld: { itbis: string; isr: string }
}

export type Range608 = {
  id: string
  series: FiscalSeries
  from: number
  to: number
  voidedOn: string
  /** `null` en las anulaciones anteriores a pedirlo: no van en el archivo. */
  dgiiType: VoidType | null
  reason: string
}
export type Report608 = {
  month: string
  taxId: string | null
  ranges: Range608[]
  /** Líneas del archivo: una por número. */
  records: number
}

export const PROBLEM_607_LABELS: Readonly<Record<Problem607, string>> = {
  TAX_ID: t('problem607_TAX_ID'), AMOUNT: t('problem607_AMOUNT'),
  MODIFIED_NCF: t('problem607_MODIFIED_NCF'),
}

/** Las que tienen importe: `Efectivo 1,180.00 · Tarjeta 500.00`. */
export const PAYMENT_FORM_LABELS: Readonly<Record<keyof PaymentForms, string>> = {
  cash: t('form607_cash'), transfer: t('form607_transfer'), card: t('form607_card'), credit: t('form607_credit'),
}
export const usedPaymentForms = (forms: PaymentForms) =>
  (Object.keys(PAYMENT_FORM_LABELS) as (keyof PaymentForms)[]).filter((form) => Number(forms[form]) !== 0)
