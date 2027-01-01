import type { Schemas } from './api'

/** Responses of `/companies/{id}/analytics/...` (the backend's docs/analytics-api.md). Money as decimal text. */
export type AnalyticsRange = Schemas['AnalyticsBodies.Range']
export type AnalyticsRangeParams = { companyId: number; from?: string; to?: string }

export type SalesTotals = Schemas['AnalyticsBodies.SalesTotals']
export type PurchaseTotals = Schemas['AnalyticsBodies.PurchaseTotals']
export type AnalyticsSummary = Schemas['AnalyticsBodies.Summary']

export type DailySale = Schemas['AnalyticsBodies.DailySale']
export type DailySales = Schemas['AnalyticsBodies.DailySales']

/** Estimated close of the current month. `projected` is `null` if there are fewer than 14 days of history. */
export type SalesProjection = Schemas['AnalyticsBodies.SalesProjection']

export type SalesDrop = Schemas['AnalyticsBodies.SalesDrop']
export type InactiveCustomer = Schemas['AnalyticsBodies.InactiveCustomer']
/** `salesDrop` is `null` if there is no drop or if it could not be evaluated. `inactiveCustomers` carries up to 10 of `inactiveCustomerCount`. */
export type DashboardAlerts = Schemas['AnalyticsBodies.Alerts']

export const PURCHASE_TYPES = ['PURCHASE', 'EXPENSE', 'ASSET'] as const
export type PurchaseType = (typeof PURCHASE_TYPES)[number]
export type DailyPurchase = Schemas['AnalyticsBodies.DailyPurchase']
export type DailyPurchases = Schemas['AnalyticsBodies.DailyPurchases']

export const ITEM_TYPES = ['PRODUCT', 'SERVICE'] as const
export type ItemType = (typeof ITEM_TYPES)[number]
export type TopProduct = Schemas['AnalyticsBodies.TopProduct']
export type TopProducts = Schemas['AnalyticsBodies.TopProducts']
export type TopProductsParams = AnalyticsRangeParams & { limit?: number; itemType?: ItemType }
