import { baseApi, companyPath } from '@/apis/client'
import type { It1Draft, It1Entries, PurchasesIt1, SalesIt1 } from '@/services/reports/it1'
import type { TaxReportParams } from '@/services/reports/taxReport'

/** Draft of the IT-1 (the backend's docs/tax-report-it1.md): sales and purchases belong to two services. */
export const it1Api = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getSalesIt1: build.query<SalesIt1, TaxReportParams>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/reports/it1/sales'), params: { month } }),
      providesTags: ['Invoice', 'Receivable'],
    }),
    getPurchasesIt1: build.query<PurchasesIt1, TaxReportParams>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/reports/it1/purchases'), params: { month } }),
      providesTags: ['Purchase', 'Payable', 'Supplier'],
    }),
    /** Without invalidating: the screen already shows what was saved and queries again on entering or changing month. */
    saveIt1Draft: build.mutation<It1Draft, TaxReportParams & { draft: It1Entries & { newCredit: string } }>({
      query: ({ companyId, month, draft }) => ({ url: companyPath(companyId, '/reports/it1/draft'), method: 'PUT', params: { month }, body: draft }),
    }),
  }),
})

export const { useGetSalesIt1Query, useGetPurchasesIt1Query, useSaveIt1DraftMutation } = it1Api
