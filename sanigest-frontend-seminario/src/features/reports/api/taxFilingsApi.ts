import { baseApi, companyPath } from '@/shared/api'
import type { TaxFilings, TaxForm } from '../model/taxFilings'
import type { TaxReportParams } from '../model/taxReport'

/** Declaraciones presentadas (docs/tax-filings.md del backend). La etiqueta va por empresa: "Mis clientes" muestra varias. */
export const taxFilingsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getTaxFilings: build.query<TaxFilings, TaxReportParams>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/tax-filings'), params: { month } }),
      providesTags: (_result, _error, { companyId }) => [{ type: 'TaxFiling', id: companyId }],
    }),
    // También tras un error: un 409 o un 504 significan que lo que se ve puede no ser lo vigente.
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
