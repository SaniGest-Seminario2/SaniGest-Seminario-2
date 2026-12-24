import { baseApi, companyPath } from '@/shared/api'
import type { Alerts, AnalyticsRangeParams, AnalyticsSummary, DailyPurchases, DailySales, SalesProjection, TopProducts, TopProductsParams } from '../model/types'

const paramsOf = (params: Record<string, unknown>) =>
  Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== ''))

/**
 * Analítica (analytics-service por el gateway, docs/analytics-api.md del backend). Sin `from`/`to` el servidor usa los
 * últimos 30 días. Los datos llegan por eventos: comparten las etiquetas de ventas y compras para refrescarse con ellas.
 */
export const analyticsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getAnalyticsSummary: build.query<AnalyticsSummary, AnalyticsRangeParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/analytics/summary'), params: paramsOf(params) }),
      providesTags: ['Invoice', 'Purchase'],
    }),
    getDailySales: build.query<DailySales, AnalyticsRangeParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/analytics/sales/daily'), params: paramsOf(params) }),
      providesTags: ['Invoice'],
    }),
    getSalesProjection: build.query<SalesProjection, { companyId: number }>({
      query: ({ companyId }) => ({ url: companyPath(companyId, '/analytics/sales/projection') }),
      providesTags: ['Invoice'],
    }),
    getAlerts: build.query<Alerts, { companyId: number }>({
      query: ({ companyId }) => ({ url: companyPath(companyId, '/analytics/alerts') }),
      providesTags: ['Invoice'],
    }),
    getDailyPurchases: build.query<DailyPurchases, AnalyticsRangeParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/analytics/purchases/daily'), params: paramsOf(params) }),
      providesTags: ['Purchase'],
    }),
    getTopProducts: build.query<TopProducts, TopProductsParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/analytics/products/top'), params: paramsOf(params) }),
      providesTags: ['Invoice'],
    }),
  }),
})

export const {
  useGetAlertsQuery, useGetAnalyticsSummaryQuery, useGetDailySalesQuery, useGetSalesProjectionQuery, useGetDailyPurchasesQuery,
  useGetTopProductsQuery,
} = analyticsApi
