import { baseApi, companyPath } from '@/apis/client'
import type { CashFlow, IncomeStatement, ReportParams } from '@/types/reports'

/**
 * Financial reports (the backend's docs/report-api.md). Sales, purchases and payments arrive through events: besides
 * the tags, the page requests them again each time it is opened.
 */
export const reportsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getIncomeStatement: build.query<IncomeStatement, ReportParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/reports/income-statement'), params }),
      providesTags: ['Invoice', 'Purchase', 'Movement'],
    }),
    getCashFlow: build.query<CashFlow, ReportParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/reports/cash-flow'), params }),
      providesTags: ['Movement', 'MoneyAccount'],
    }),
  }),
})

export const { useGetIncomeStatementQuery, useGetCashFlowQuery } = reportsApi
