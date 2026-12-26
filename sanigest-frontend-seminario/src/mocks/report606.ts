import { delay, http } from 'msw'
import type { Report606, Row606 } from '@/features/reports/model/report606'
import { NO_TAXES } from '@/features/purchases/model/taxes'
import { addMonths } from '@/features/reports/model/monthClosing'
import { defaultMonth } from '@/features/reports/model/taxReport'
import { apiBaseUrl } from '@/shared/config/env'
import { todayIso } from '@/shared/lib/businessDate'
import { companyOf, MOCK_LATENCY_MS, respond } from './support'

/**
 * Backend simulado del 606 (docs/tax-report-606.md del backend). Todos los meses tienen los mismos registros, salvo los
 * anteriores al último declarable, que están vacíos. Autónomo: los enlaces a compras y proveedores no existen en los demás mocks.
 */

const row = (month: string, values: Partial<Row606>): Row606 => ({
  kind: 'PURCHASE', purchaseId: 'p-1', number: 'C-0001', supplierId: 's-1', supplierName: 'Distribuidora del Este', taxId: '131246796',
  costType: '09', ncf: 'B0100000001', modifiedNcf: null, documentDate: `${month}-05`, paidOn: null, services: '0.00', goods: '0.00',
  itbis: '0.00', taxes: NO_TAXES, itbisWithheld: '0.00', isrType: null, isrWithheld: '0.00', paymentForm: '04', problems: [], ...values,
})

export function mockReport606(month: string): Report606 {
  const lawyer = { purchaseId: 'p-2', supplierId: 's-2', supplierName: 'Lic. Ana Reyes', taxId: '00113918205', costType: '02' }
  return {
    month, taxId: '130862346', drafts: 1,
    rows: [
      row(month, { goods: '10000.00', itbis: '1800.00' }),
      row(month, {
        ...lawyer, number: 'G-0001', ncf: 'B0100000045', paidOn: `${month}-20`, services: '5000.00', itbis: '900.00',
        itbisWithheld: '900.00', isrType: '02', isrWithheld: '500.00', paymentForm: '02',
      }),
      row(month, {
        kind: 'NOTE', number: 'NC-0001', ncf: 'B0400000003', modifiedNcf: 'B0100000001', documentDate: `${month}-12`, goods: '1000.00',
        itbis: '180.00', paymentForm: '06',
      }),
      row(month, {
        ...lawyer, kind: 'WITHHOLDING', purchaseId: 'p-3', number: 'G-0002', ncf: 'B0100000040', documentDate: `${addMonths(month, -1)}-28`,
        paidOn: `${month}-03`, services: '2000.00', itbis: '360.00', itbisWithheld: '360.00', isrType: '02', isrWithheld: '200.00', paymentForm: '02',
      }),
      row(month, {
        purchaseId: 'p-4', number: 'G-0003', supplierId: 's-3', supplierName: 'Taller Los Primos', taxId: null, costType: '02',
        ncf: 'B0100000007', services: '1500.00', itbis: '270.00', taxes: { ...NO_TAXES, legalTip: '150.00', itbisToCost: '270.00' }, problems: ['TAX_ID'],
      }),
    ],
    totals: { invoiced: '15500.00', itbis: '2790.00', itbisWithheld: '1260.00', isrWithheld: '700.00', taxes: { ...NO_TAXES, legalTip: '150.00', itbisToCost: '270.00' } },
    excluded: [
      { purchaseId: 'p-5', number: 'G-0004', supplierName: 'Colmado La Esquina', documentDate: `${month}-08`, total: '350.00', reason: 'WITHOUT_NCF' },
      { purchaseId: 'p-6', number: 'G-0005', supplierName: 'Estación Norte', documentDate: `${month}-09`, total: '1200.00', reason: 'CONSUMER' },
    ],
    withheld: [
      { concept: 'ISR_FEES', rate: '10.00', base: '7000.00', amount: '700.00' },
      { concept: 'ITBIS_INDIVIDUAL', rate: '100.00', base: '1260.00', amount: '1260.00' },
    ],
  }
}

const empty = (month: string): Report606 => ({
  month, taxId: '130862346', rows: [], totals: { invoiced: '0.00', itbis: '0.00', itbisWithheld: '0.00', isrWithheld: '0.00', taxes: NO_TAXES },
  excluded: [], drafts: 0, withheld: [],
})

/** Un formato de la DGII y su archivo. `lines`: lo que distingue cada fila; el formato completo lo escribe y lo prueba el servidor. */
export function taxReportHandler<T extends { month: string; taxId: string | null }>(format: string, report: (month: string) => T,
  empty: (month: string) => T, lines: (report: T) => string[], { latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number }) {
  const url = `${apiBaseUrl}/companies/:companyId/reports/${format}`
  const answer = (build: (report: T) => unknown) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const month = new URL(request.url).searchParams.get('month') ?? ''
      if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) return respond(400, false, 'Error de validación', 'month: Debe ser un mes AAAA-MM')
      const today = todayIso()
      if (month > today.slice(0, 7)) return respond(400, false, 'Error de validación', 'month: No puede ser un mes futuro')
      return respond(200, true, 'OK', build(month < defaultMonth(today) ? empty(month) : report(month)))
    }
  return [
    http.get(url, answer((data) => data)),
    http.get(`${url}/file`, answer((data) => {
      const period = data.month.replace('-', '')
      const written = lines(data)
      return {
        fileName: `DGII_F_${format}_${data.taxId}_${period}.TXT`, records: written.length,
        content: [`${format}|${data.taxId}|${period}|${written.length}`, ...written].join('\r\n'),
      }
    })),
  ]
}

export function createReport606Handlers(options: { latencyMs?: number } = {}) {
  return taxReportHandler('606', mockReport606, empty,
    ({ rows }) => rows.filter((r) => r.problems.length === 0).map((r) => `${r.taxId}|${r.ncf}`), options)
}
