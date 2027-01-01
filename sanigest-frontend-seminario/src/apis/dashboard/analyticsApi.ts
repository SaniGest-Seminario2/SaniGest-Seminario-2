import { baseApi, companyPath } from '@/apis/client'
import type { DashboardAlerts, AnalyticsRangeParams, AnalyticsSummary, DailyPurchases, DailySales, SalesProjection, TopProducts, TopProductsParams } from '@/types/dashboard'

const paramsOf = (params: Record<string, unknown>) =>
  Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== ''))

/**
 * Analytics (analytics-service through the gateway, the backend's docs/analytics-api.md). Without `from`/`to` the server
 * uses the last 30 days. The data arrives through events: it shares the tags of sales and purchases so as to refresh
 * with them.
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
    getAlerts: build.query<DashboardAlerts, { companyId: number }>({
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
