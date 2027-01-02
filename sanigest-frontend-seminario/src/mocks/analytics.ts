import { delay, http } from 'msw'
import { ITEM_TYPES, type DashboardAlerts, type DailyPurchase, type DailySale, type SalesProjection, type TopProduct } from '@/types/dashboard'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { averageOf } from './sales'
import { companyOf, dateParam, enumParam, MOCK_LATENCY_MS, queryInt, respondWith } from './mockSupport'

/**
 * Simulated analytics backend: same rules as analytics-service. Without `from`/`to`
 * it is the last 30 days; the range cannot exceed 366 days. Deterministic data: one sale each day with an even day of the
 * month (cash) and each multiple of 3 (credit); one purchase on Mondays and one expense on the 15th.
 */

const MAX_DAYS = 366
const HISTORY_DAYS = 56

type DateRange = { from: string; to: string }

function rangeOf(url: URL, today: string): DateRange | ReturnType<typeof respondWith> {
  const errors: string[] = []
  const from = dateParam(url, 'from', errors)
  const to = dateParam(url, 'to', errors)
  if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
  const end = to ?? (from ? addDays(from, 29) : today)
  const start = from ?? addDays(end, -29)
  if (start > end) return respondWith(400, false, 'Error de validación', 'from: Debe ser anterior o igual a to')
  if (addDays(start, MAX_DAYS - 1) < end) return respondWith(400, false, 'Error de validación', `El rango no puede superar ${MAX_DAYS} días`)
  return { from: start, to: end }
}

function eachDay({ from, to }: DateRange): string[] {
  const out: string[] = []
  for (let d = from; d <= to; d = addDays(d, 1)) out.push(d)
  return out
}

const dayOfMonth = (day: string) => Number(day.slice(8, 10))
const weekdayOf = (day: string) => new Date(`${day}T12:00:00Z`).getUTCDay()

function salesOf(range: DateRange): DailySale[] {
  return eachDay(range).flatMap((day) => {
    const dayNumber = dayOfMonth(day)
    const cash = dayNumber % 2 === 0 ? fromCents(BigInt(1500_00 + dayNumber * 125_50)) : '0.00'
    const credit = dayNumber % 3 === 0 ? fromCents(BigInt(4200_00 + dayNumber * 310_00)) : '0.00'
    const count = (dayNumber % 2 === 0 ? 2 : 0) + (dayNumber % 3 === 0 ? 1 : 0)
    return count === 0 ? [] : [{ day, count, total: addMoney(cash, credit), cash, credit }]
  })
}

function purchasesOf(range: DateRange): DailyPurchase[] {
  return eachDay(range).flatMap((day): DailyPurchase[] => [
    ...(weekdayOf(day) === 1 ? [{ day, type: 'PURCHASE' as const, count: 1, total: '3800.00' }] : []),
    ...(dayOfMonth(day) === 15 ? [{ day, type: 'EXPENSE' as const, count: 1, total: '12500.00' }] : []),
  ])
}

/** The same averages as analytics-service (56 days per day of the week), with the history always complete. */
function projectionOf(today: string): SalesProjection {
  const totalOf = (range: DateRange) => sumAmounts(salesOf(range).map((sale) => sale.total))
  const [year, month] = today.split('-').map(Number)
  const first = `${today.slice(0, 7)}-01`
  const last = new Date(Date.UTC(year, month, 0)).toISOString().slice(0, 10)
  const previousLast = addDays(first, -1)
  const history = salesOf({ from: addDays(today, -HISTORY_DAYS), to: addDays(today, -1) })
  /** Sum of the 8 samples of that day of the week: the average × 8, so as to divide only once. */
  const countSamples = (day: string) => history.filter((sale) => weekdayOf(sale.day) === weekdayOf(day)).reduce((total, sale) => total + toCents(sale.total), 0n)
  const weeks = BigInt(HISTORY_DAYS / 7)
  const soldToday = toCents(totalOf({ from: today, to: today })) * weeks
  const restOfToday = countSamples(today) > soldToday ? countSamples(today) - soldToday : 0n
  const rest = today === last ? [] : eachDay({ from: addDays(today, 1), to: last })
  const pending = (rest.reduce((total, day) => total + countSamples(day), restOfToday) + weeks / 2n) / weeks
  const actual = totalOf({ from: first, to: today })
  return {
    month: { from: first, to: last }, asOf: today, actual, projected: addMoney(actual, fromCents(pending)),
    previousMonth: totalOf({ from: `${previousLast.slice(0, 7)}-01`, to: previousLast }), historyDays: HISTORY_DAYS,
  }
}

/** Fixed example relative to today. The ids are those of the first two customers of the customer mock. */
function alertsOf(companyId: number, today: string): DashboardAlerts {
  const createCustomer = (index: number, daysSince: number, usualIntervalDays: number, total: string) => ({
    customerId: `00000000-0000-4000-9000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`,
    lastPurchase: addDays(today, -daysSince), daysSince, usualIntervalDays, total,
  })
  return {
    asOf: today, salesEvaluated: true,
    salesDrop: { period: { from: addDays(today, -14), to: addDays(today, -1) }, total: '32500.00', expected: '50000.00' },
    inactiveCustomerCount: 2, inactiveCustomers: [createCustomer(0, 45, 12, '86400.00'), createCustomer(1, 21, 5, '31250.00')],
  }
}

type SoldItem = Omit<TopProduct, 'quantity' | 'total'>
const SHIRT: SoldItem = { productId: '00000000-0000-4000-8000-0000000000b0', productName: 'Camiseta', itemType: 'PRODUCT' }
const PRODUCTS: readonly (SoldItem & { parent?: SoldItem })[] = [
  { productId: '00000000-0000-4000-8000-0000000000a1', productName: 'Guantes de nitrilo', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a2', productName: 'Desinfectante 1 gal', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a3', productName: 'Limpieza profunda', itemType: 'SERVICE' },
  { productId: '00000000-0000-4000-8000-0000000000a4', productName: 'Mascarillas KN95', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a5', productName: 'Toallas de papel', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a6', productName: 'Fumigación', itemType: 'SERVICE' },
  { productId: '00000000-0000-4000-8000-0000000000a7', productName: 'Jabón líquido 1 gal', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a8', productName: 'Bolsas de basura', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000b1', productName: 'Camiseta - M / Rojo', itemType: 'PRODUCT', parent: SHIRT },
  { productId: '00000000-0000-4000-8000-0000000000b2', productName: 'Camiseta - S / Azul', itemType: 'PRODUCT', parent: SHIRT },
]
/** Weight of each product in the sales: 10, 9, …, 1 out of 55 parts. */
const WEIGHT_TOTAL = BigInt((PRODUCTS.length * (PRODUCTS.length + 1)) / 2)

const sumAmounts = (list: readonly string[]) => addMoney('0.00', ...list)

type AnalyticsHandlerOptions = { latencyMs?: number; now?: () => Date }

export function createAnalyticsHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date() }: AnalyticsHandlerOptions = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/analytics`
  const withRange = (handler: (range: DateRange, url: URL) => Response) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const range = rangeOf(url, todayIso(now()))
      return 'from' in range ? handler(range as DateRange, url) : range
    }
  return [
    http.get(`${base}/summary`, withRange((range) => {
      const sales = salesOf(range)
      const purchases = purchasesOf(range)
      const total = sumAmounts(sales.map((sale) => sale.total))
      const count = sales.reduce((total, sale) => total + sale.count, 0)
      const byType = (type: string) => sumAmounts(purchases.filter((purchase) => purchase.type === type).map((purchase) => purchase.total))
      const purchaseTotal = sumAmounts(purchases.map((purchase) => purchase.total))
      return respondWith(200, true, 'OK', {
        range,
        sales: {
          count, subtotal: total, discount: '0.00', itbis: '0.00', total,
          cash: sumAmounts(sales.map((sale) => sale.cash)), credit: sumAmounts(sales.map((sale) => sale.credit)), averageTicket: averageOf(total, count),
        },
        purchases: {
          count: purchases.reduce((total, purchase) => total + purchase.count, 0), total: purchaseTotal,
          purchases: byType('PURCHASE'), expenses: byType('EXPENSE'), assets: byType('ASSET'),
        },
        net: subtractMoney(total, purchaseTotal),
      })
    })),
    http.get(`${base}/sales/daily`, withRange((range) => respondWith(200, true, 'OK', { range, days: salesOf(range) }))),
    http.get(`${base}/sales/projection`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respondWith(200, true, 'OK', projectionOf(todayIso(now())))
    }),
    http.get(`${base}/alerts`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respondWith(200, true, 'OK', alertsOf(companyId, todayIso(now())))
    }),
    http.get(`${base}/purchases/daily`, withRange((range) => respondWith(200, true, 'OK', { range, days: purchasesOf(range) }))),
    http.get(`${base}/products/top`, withRange((range, url) => {
      const errors: string[] = []
      const limit = queryInt(url, 'limit', 0, 50, 10, errors) || 10
      const itemType = enumParam(url, 'itemType', ITEM_TYPES, errors)
      const grouped = enumParam(url, 'groupVariants', ['true', 'false'], errors) === 'true'
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
      const salesCents = salesOf(range).reduce((total, sale) => total + toCents(sale.total), 0n)
      const days = salesOf(range).length
      const sold = new Map<string, SoldItem & { weight: number }>()
      PRODUCTS.forEach(({ parent, ...line }, index) => {
        const item = (grouped && parent) || line
        const weight = (sold.get(item.productId)?.weight ?? 0) + PRODUCTS.length - index
        if (days > 0 && (!itemType || item.itemType === itemType)) sold.set(item.productId, { ...item, weight })
      })
      const products = [...sold.values()].sort((first, second) => second.weight - first.weight).slice(0, limit).map(({ weight, ...item }) => ({
        ...item, quantity: String(days * weight), total: fromCents((salesCents * BigInt(weight)) / WEIGHT_TOTAL),
      }))
      return respondWith(200, true, 'OK', { range, products, hasVariants: days > 0 })
    })),
  ]
}
