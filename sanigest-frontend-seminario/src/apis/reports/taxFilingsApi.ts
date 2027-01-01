import { baseApi, companyPath } from '@/apis/client'
import type { TaxFilings, TaxForm } from '@/services/reports/taxFilings'
import type { TaxReportParams } from '@/services/reports/taxReport'

/** Filed returns (the backend's docs/tax-filings.md). The tag goes per company: "Mis clientes" shows several. */
export const taxFilingsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getTaxFilings: build.query<TaxFilings, TaxReportParams>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/tax-filings'), params: { month } }),
      providesTags: (_result, _error, { companyId }) => [{ type: 'TaxFiling', id: companyId }],
    }),
    // Also after an error: a 409 or a 504 mean that what is shown may not be the current state.
    markTaxFiling: build.mutation<TaxFilings, TaxReportParams & { form: TaxForm; filedOn: string }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/tax-filings/mark'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { companyId }) => [{ type: 'TaxFiling', id: companyId }],
    }),
    undoTaxFiling: build.mutation<TaxFilings, TaxReportParams & { form: TaxForm }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/tax-filings/undo'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { companyId }) => [{ type: 'TaxFiling', id: companyId }],
    }),
  }),
})

export const { useGetTaxFilingsQuery, useMarkTaxFilingMutation, useUndoTaxFilingMutation } = taxFilingsApi
