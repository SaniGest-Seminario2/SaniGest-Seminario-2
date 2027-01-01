import { baseApi, companyPath } from '@/apis/client'
import type { Sale, SalesListParams, SalesPage } from '@/types/sales'

/**
 * billing-service's sales: `GET /companies/{id}/sales` and `/sales/{invoiceId}` (the backend's docs/sale-api.md; notes in ./contract.md). They are issued
 * invoices: they share the `Invoice` tag, so issuing an invoice or recording a collection refreshes the list.
 */
export const salesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getSales: build.query<SalesPage, SalesListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/sales'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: ['Invoice'],
    }),
    /** A sale (404 if it does not exist, is a draft or belongs to another company). */
    getSale: build.query<Sale, { companyId: number; invoiceId: string }>({
      query: ({ companyId, invoiceId }) => companyPath(companyId, `/sales/${encodeURIComponent(invoiceId)}`),
      providesTags: ['Invoice'],
    }),
  }),
})

export const { useGetSaleQuery, useGetSalesQuery } = salesApi
