import { delay, http } from 'msw'
import { NO_FORMS } from '@/mocks/salesTaxReports'
import { IT1_FIELDS, type It1Draft, type PurchasesIt1, type SalesIt1 } from '@/services/reports/it1'
import { addMonths } from '@/services/reports/monthClosing'
import { apiBaseUrl } from '@/shared/config/env'
import { todayIso } from '@/shared/lib/businessDate'
import { companyOf, MOCK_LATENCY_MS, respondWith } from './mockSupport'

/** Simulated IT-1 backend (the backend's docs/tax-report-it1.md). All the months have the same figures; the drafts are stored in memory. */

export const mockSalesIt1 = (month: string): SalesIt1 => ({
  month, fiscalCredit: { count: 12, amount: '400000.00' }, consumer: { count: 38, amount: '100000.00' },
  specialRegime: { count: 0, amount: '0.00' }, government: { count: 0, amount: '0.00' },
  creditNotes: { count: 2, amount: '30000.00' }, lateCreditNotes: { count: 1, amount: '10000.00' },
  paymentForms: { ...NO_FORMS, cash: '118000.00', transfer: '236000.00', card: '59000.00', credit: '147000.00' },
  income: [{ incomeType: 'OPERATIONS', amount: '460000.00' }, { incomeType: 'ASSET_SALE', amount: '20000.00' }],
  taxed18: '300000.00', taxed16: '40000.00', assetSales: '20000.00', exempt: '120000.00', exemptByDestination: '0.00', mostlyServices: false,
  itbis: '64000.00', itbisWithheld: '1080.00', drafts: 1, draft: null, carriedCredit: null,
})

export const mockPurchasesIt1 = (month: string): PurchasesIt1 => ({
  month, toCost: { goods: '0.00', services: '270.00' }, deductible: { goods: '27000.00', services: '5400.00' },
  proportional: { goods: '3600.00', services: '1800.00' }, leftOut: '180.00', drafts: 0,
  withheld: {
    individuals: '1260.00', companiesFull: '0.00', companiesPartial: '540.00', simplified18: '0.00', simplified16: '0.00', informal18: '360.00', informal16: '0.00',
  },
})

export function createIt1Handlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const drafts = new Map<string, It1Draft>()
  const url = `${apiBaseUrl}/companies/:companyId/reports/it1`
  const answerWith = (build: (month: string, body: () => Promise<unknown>) => unknown) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const month = new URL(request.url).searchParams.get('month') ?? ''
      if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) return respondWith(400, false, 'Error de validación', 'month: Debe ser un mes AAAA-MM')
      if (month > todayIso().slice(0, 7)) return respondWith(400, false, 'Error de validación', 'month: No puede ser un mes futuro')
      return respondWith(200, true, 'OK', await build(month, () => request.json()))
    }
  return [
    http.get(`${url}/sales`, answerWith((month) => ({
      ...mockSalesIt1(month), draft: drafts.get(month) ?? null, carriedCredit: drafts.get(addMonths(month, -1))?.newCredit ?? null,
    }))),
    http.get(`${url}/purchases`, answerWith(mockPurchasesIt1)),
    http.put(`${url}/draft`, answerWith(async (month, body) => {
      const sent = await body() as Record<string, unknown>
      const known = Object.fromEntries([...IT1_FIELDS, 'newCredit'].map((name) => [name, sent[name]]))
      const draft = { ...known, savedAt: new Date().toISOString() } as It1Draft
      drafts.set(month, draft)
      return draft
    })),
  ]
}
