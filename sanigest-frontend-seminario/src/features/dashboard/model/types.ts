/** Respuestas de `/companies/{id}/analytics/...` (docs/analytics-api.md del backend). Dinero como texto decimal. */
export type AnalyticsRange = { from: string; to: string }
export type AnalyticsRangeParams = { companyId: number; from?: string; to?: string }

export type SalesTotals = {
  count: number; subtotal: string; discount: string; itbis: string; total: string
  cash: string; credit: string; averageTicket: string
}
export type PurchaseTotals = { count: number; total: string; purchases: string; expenses: string; assets: string }
export type AnalyticsSummary = { range: AnalyticsRange; sales: SalesTotals; purchases: PurchaseTotals; net: string }

export type DailySale = { day: string; count: number; total: string; cash: string; credit: string }
export type DailySales = { range: AnalyticsRange; days: DailySale[] }

/** Cierre estimado del mes en curso. `projected` es `null` si hay menos de 14 días de historial. */
export type SalesProjection = {
  month: AnalyticsRange; asOf: string; actual: string; projected: string | null; previousMonth: string; historyDays: number
}

export type SalesDrop = { period: AnalyticsRange; total: string; expected: string }
export type InactiveCustomer = {
  customerId: string; lastPurchase: string; daysSince: number; usualIntervalDays: number; total: string
}
/** `salesDrop` es `null` si no hay caída o si no se pudo evaluar. `inactiveCustomers` trae hasta 10 de `inactiveCustomerCount`. */
export type Alerts = {
  asOf: string; salesEvaluated: boolean; salesDrop: SalesDrop | null
  inactiveCustomerCount: number; inactiveCustomers: InactiveCustomer[]
}

export const PURCHASE_TYPES = ['PURCHASE', 'EXPENSE', 'ASSET'] as const
export type PurchaseType = (typeof PURCHASE_TYPES)[number]
export type DailyPurchase = { day: string; type: PurchaseType; count: number; total: string }
export type DailyPurchases = { range: AnalyticsRange; days: DailyPurchase[] }

export const ITEM_TYPES = ['PRODUCT', 'SERVICE'] as const
export type ItemType = (typeof ITEM_TYPES)[number]
export type TopProduct = { productId: string; productName: string; itemType: ItemType; quantity: string; total: string }
export type TopProducts = { range: AnalyticsRange; products: TopProduct[] }
export type TopProductsParams = AnalyticsRangeParams & { limit?: number; itemType?: ItemType }
