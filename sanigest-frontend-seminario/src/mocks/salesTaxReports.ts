import type { Range608, Report607, Report608, Row607 } from '@/features/reports/model/salesTaxReports'
import { addMonths } from '@/features/reports/model/monthClosing'
import { NO_ADDED_TAXES } from '@/features/shared-ledger/model/addedTaxes'
import { taxReportHandler } from './report606'

/**
 * Backend simulado del 607 y el 608 (docs/tax-report-607-608.md del backend), con los mismos criterios que el del 606. Los enlaces a
 * facturas no existen en los demás mocks.
 */

const TAX_ID = '130862346'
export const NO_FORMS = { cash: '0.00', transfer: '0.00', card: '0.00', credit: '0.00' }
const row = (month: string, values: Partial<Row607>): Row607 => ({
  kind: 'INVOICE', invoiceId: 'i-1', number: 'FAC-000001', customerId: 'c-1', customerName: 'Comercial Duarte SRL', taxId: '131246796',
  ncf: 'B0100000001', modifiedNcf: null, issueDate: `${month}-05`, withheldOn: null, incomeType: 'OPERATIONS', amount: '0.00', itbis: '0.00', itbisWithheld: '0.00',
  isrWithheld: '0.00', taxes: NO_ADDED_TAXES, paymentForms: NO_FORMS, problems: [], ...values,
})

export const mockReport607 = (month: string): Report607 => ({
  month, taxId: TAX_ID, electronic: 2, drafts: 1,
  rows: [
    row(month, {
      kind: 'WITHHOLDING', invoiceId: 'i-0', number: 'FAC-000000', ncf: 'B0100000000', issueDate: `${addMonths(month, -1)}-20`,
      withheldOn: `${month}-10`, amount: '20000.00', itbis: '3600.00', itbisWithheld: '1080.00', isrWithheld: '1000.00',
      paymentForms: { ...NO_FORMS, credit: '23600.00' },
    }),
    row(month, {
      incomeType: 'RENTAL', amount: '10000.00', itbis: '1800.00', taxes: { ...NO_ADDED_TAXES, legalTip: '1000.00' },
      paymentForms: { ...NO_FORMS, credit: '12800.00' },
    }),
    row(month, {
      kind: 'CREDIT_NOTE', number: 'NC-000001', ncf: 'B0400000001', modifiedNcf: 'B0100000001', issueDate: `${month}-12`, incomeType: 'RENTAL',
      amount: '1000.00', itbis: '180.00', taxes: { ...NO_ADDED_TAXES, legalTip: '100.00' }, paymentForms: { ...NO_FORMS, cash: '500.00', credit: '780.00' },
    }),
    row(month, {
      invoiceId: 'i-2', number: 'FAC-000002', ncf: 'B0200000009', customerId: 'c-2', customerName: 'Ángel Pérez', taxId: null,
      issueDate: `${month}-15`, amount: '300000.00', itbis: '54000.00', paymentForms: { ...NO_FORMS, transfer: '354000.00' }, problems: ['TAX_ID'],
    }),
  ],
  totals: { invoiced: '309000.00', itbis: '55620.00', itbisWithheld: '1080.00', isrWithheld: '1000.00', taxes: { ...NO_ADDED_TAXES, legalTip: '900.00' } },
  consumer: {
    count: 38, amount: '95000.00', itbis: '17100.00', taxes: { ...NO_ADDED_TAXES, legalTip: '9500.00' },
    paymentForms: { ...NO_FORMS, cash: '80000.00', card: '41600.00' },
  },
  withheld: { itbis: '1080.00', isr: '1500.00' },
})

const range = (month: string, values: Partial<Range608>): Range608 => ({
  id: 'v-1', series: 'B02', from: 91, to: 100, voidedOn: `${month}-18`, dgiiType: '10', reason: 'Talonario perdido', ...values,
})
export const mockReport608 = (month: string): Report608 => ({
  month, taxId: TAX_ID, records: 11,
  ranges: [
    range(month, {}), range(month, { id: 'v-2', series: 'B01', from: 7, to: 7, dgiiType: '08', reason: 'Se saltó un número' }),
    range(month, { id: 'v-3', series: 'B04', from: 1, to: 5, dgiiType: null, reason: 'El rango venció' }),
  ],
})

const empty607 = (month: string): Report607 => ({
  month, taxId: TAX_ID, rows: [], totals: { invoiced: '0.00', itbis: '0.00', itbisWithheld: '0.00', isrWithheld: '0.00', taxes: NO_ADDED_TAXES },
  consumer: { count: 0, amount: '0.00', itbis: '0.00', taxes: NO_ADDED_TAXES, paymentForms: NO_FORMS }, electronic: 0, drafts: 0, withheld: { itbis: '0.00', isr: '0.00' },
})
const empty608 = (month: string): Report608 => ({ month, taxId: TAX_ID, ranges: [], records: 0 })

export function createSalesTaxReportHandlers(options: { latencyMs?: number } = {}) {
  return [
    ...taxReportHandler('607', mockReport607, empty607,
      ({ rows }) => rows.filter((r) => r.problems.length === 0).map((r) => `${r.taxId}|${r.ncf}`), options),
    ...taxReportHandler('608', mockReport608, empty608, ({ ranges }) => ranges.filter((r) => r.dgiiType !== null).flatMap((r) =>
      Array.from({ length: r.to - r.from + 1 }, (_, i) => `${r.series}${String(r.from + i).padStart(8, '0')}|${r.voidedOn.replaceAll('-', '')}|${r.dgiiType}`)),
    options),
  ]
}
