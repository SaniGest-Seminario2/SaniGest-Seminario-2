import { baseApi, companyPath } from '@/shared/api'
import type { CashFlow, IncomeStatement, ReportParams } from '../model/types'

/**
 * Reportes financieros (docs/report-api.md del backend). Las ventas, compras y pagos llegan por eventos: además de las
 * etiquetas, la página vuelve a pedirlos cada vez que se abre.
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
