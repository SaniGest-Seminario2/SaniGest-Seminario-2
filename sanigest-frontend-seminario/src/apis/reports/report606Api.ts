import { baseApi, companyPath } from '@/apis/client'
import type { Report606 } from '@/services/reports/report606'
import type { TaxReportFile, TaxReportParams } from '@/services/reports/taxReport'

export const report606Api = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getReport606: build.query<Report606, TaxReportParams>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/reports/606'), params: { month } }),
      providesTags: ['Purchase', 'Payable', 'Supplier'],
    }),
    /** The server writes the TXT with what there is at that moment: it is not cached. */
    getFile606: build.query<TaxReportFile, TaxReportParams>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/reports/606/file'), params: { month } }),
      keepUnusedDataFor: 0,
    }),
  }),
})

export const { useGetReport606Query, useLazyGetFile606Query } = report606Api
