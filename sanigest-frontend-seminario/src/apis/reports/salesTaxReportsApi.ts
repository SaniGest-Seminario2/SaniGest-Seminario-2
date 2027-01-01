import { baseApi, companyPath } from '@/apis/client'
import type { Report607, Report608 } from '@/services/reports/salesTaxReports'
import type { TaxReportFile, TaxReportParams } from '@/services/reports/taxReport'

const buildReportQuery = (path: string) => ({ companyId, month }: TaxReportParams) => ({ url: companyPath(companyId, path), params: { month } })

export const salesTaxReportsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getReport607: build.query<Report607, TaxReportParams>({
      query: buildReportQuery('/reports/607'),
      providesTags: ['Invoice', 'Receivable'],
    }),
    getReport608: build.query<Report608, TaxReportParams>({
      query: buildReportQuery('/reports/608'),
      providesTags: ['FiscalSequence'],
    }),
    /** The server writes the TXT files with what there is at that moment: they are not cached. */
    getFile607: build.query<TaxReportFile, TaxReportParams>({ query: buildReportQuery('/reports/607/file'), keepUnusedDataFor: 0 }),
    getFile608: build.query<TaxReportFile, TaxReportParams>({ query: buildReportQuery('/reports/608/file'), keepUnusedDataFor: 0 }),
  }),
})

export const { useGetReport607Query, useGetReport608Query, useLazyGetFile607Query, useLazyGetFile608Query } = salesTaxReportsApi
