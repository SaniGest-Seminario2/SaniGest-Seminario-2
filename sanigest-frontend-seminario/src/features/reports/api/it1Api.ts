import { baseApi, companyPath } from '@/shared/api'
import type { It1Draft, It1Entries, PurchasesIt1, SalesIt1 } from '../model/it1'
import type { TaxReportParams } from '../model/taxReport'

/** Borrador del IT-1 (docs/tax-report-it1.md del backend): las ventas y las compras son de dos servicios. */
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
    /** Sin invalidar: la pantalla ya muestra lo guardado y vuelve a consultar al entrar o cambiar de mes. */
    saveIt1Draft: build.mutation<It1Draft, TaxReportParams & { draft: It1Entries & { newCredit: string } }>({
      query: ({ companyId, month, draft }) => ({ url: companyPath(companyId, '/reports/it1/draft'), method: 'PUT', params: { month }, body: draft }),
    }),
  }),
})

export const { useGetSalesIt1Query, useGetPurchasesIt1Query, useSaveIt1DraftMutation } = it1Api
