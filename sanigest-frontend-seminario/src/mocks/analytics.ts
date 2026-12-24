import { delay, http } from 'msw'
import { ITEM_TYPES, type Alerts, type DailyPurchase, type DailySale, type SalesProjection, type TopProduct } from '@/features/dashboard/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { averageOf } from './sales'
import { companyOf, dateParam, enumParam, MOCK_LATENCY_MS, queryInt, respond } from './support'

/**
 * Backend simulado de analítica (docs/analytics-api.md del backend): mismas reglas que analytics-service. Sin `from`/`to`
 * son los últimos 30 días; el rango no puede superar 366 días. Datos deterministas: una venta cada día con día del mes
 * par (contado) y cada múltiplo de 3 (crédito); una compra los lunes y un gasto el día 15.
 */

const MAX_DAYS = 366
const HISTORY_DAYS = 56

type Range = { from: string; to: string }

function rangeOf(url: URL, today: string): Range | ReturnType<typeof respond> {
  const errors: string[] = []
  const from = dateParam(url, 'from', errors)
  const to = dateParam(url, 'to', errors)
  if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
  const end = to ?? (from ? addDays(from, 29) : today)
  const start = from ?? addDays(end, -29)
  if (start > end) return respond(400, false, 'Error de validación', 'from: Debe ser anterior o igual a to')
  if (addDays(start, MAX_DAYS - 1) < end) return respond(400, false, 'Error de validación', `El rango no puede superar ${MAX_DAYS} días`)
  return { from: start, to: end }
}

function eachDay({ from, to }: Range): string[] {
  const out: string[] = []
  for (let d = from; d <= to; d = addDays(d, 1)) out.push(d)
  return out
}

const dayOfMonth = (day: string) => Number(day.slice(8, 10))
const weekday = (day: string) => new Date(`${day}T12:00:00Z`).getUTCDay()

function salesOf(range: Range): DailySale[] {
  return eachDay(range).flatMap((day) => {
    const n = dayOfMonth(day)
    const cash = n % 2 === 0 ? fromCents(BigInt(1500_00 + n * 125_50)) : '0.00'
    const credit = n % 3 === 0 ? fromCents(BigInt(4200_00 + n * 310_00)) : '0.00'
    const count = (n % 2 === 0 ? 2 : 0) + (n % 3 === 0 ? 1 : 0)
    return count === 0 ? [] : [{ day, count, total: addMoney(cash, credit), cash, credit }]
  })
}

function purchasesOf(range: Range): DailyPurchase[] {
  return eachDay(range).flatMap((day): DailyPurchase[] => [
    ...(weekday(day) === 1 ? [{ day, type: 'PURCHASE' as const, count: 1, total: '3800.00' }] : []),
    ...(dayOfMonth(day) === 15 ? [{ day, type: 'EXPENSE' as const, count: 1, total: '12500.00' }] : []),
  ])
}

/** Los mismos promedios que analytics-service (56 días por día de la semana), con historial siempre completo. */
function projectionOf(today: string): SalesProjection {
  const totalOf = (range: Range) => sum(salesOf(range).map((d) => d.total))
  const [year, month] = today.split('-').map(Number)
  const first = `${today.slice(0, 7)}-01`
  const last = new Date(Date.UTC(year, month, 0)).toISOString().slice(0, 10)
  const previousLast = addDays(first, -1)
  const history = salesOf({ from: addDays(today, -HISTORY_DAYS), to: addDays(today, -1) })
  /** Suma de las 8 muestras de ese día de la semana: el promedio × 8, para dividir una sola vez. */
  const samples = (day: string) => history.filter((d) => weekday(d.day) === weekday(day)).reduce((n, d) => n + toCents(d.total), 0n)
  const weeks = BigInt(HISTORY_DAYS / 7)
  const soldToday = toCents(totalOf({ from: today, to: today })) * weeks
  const restOfToday = samples(today) > soldToday ? samples(today) - soldToday : 0n
  const rest = today === last ? [] : eachDay({ from: addDays(today, 1), to: last })
  const pending = (rest.reduce((n, day) => n + samples(day), restOfToday) + weeks / 2n) / weeks
  const actual = totalOf({ from: first, to: today })
  return {
    month: { from: first, to: last }, asOf: today, actual, projected: addMoney(actual, fromCents(pending)),
    previousMonth: totalOf({ from: `${previousLast.slice(0, 7)}-01`, to: previousLast }), historyDays: HISTORY_DAYS,
  }
}

/** Ejemplo fijo relativo a hoy. Los ids son los de los dos primeros clientes del mock de clientes. */
function alertsOf(companyId: number, today: string): Alerts {
  const customer = (i: number, daysSince: number, usualIntervalDays: number, total: string) => ({
    customerId: `00000000-0000-4000-9000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
    lastPurchase: addDays(today, -daysSince), daysSince, usualIntervalDays, total,
  })
  return {
    asOf: today, salesEvaluated: true,
    salesDrop: { period: { from: addDays(today, -14), to: addDays(today, -1) }, total: '32500.00', expected: '50000.00' },
    inactiveCustomerCount: 2, inactiveCustomers: [customer(0, 45, 12, '86400.00'), customer(1, 21, 5, '31250.00')],
  }
}

const PRODUCTS: readonly Omit<TopProduct, 'quantity' | 'total'>[] = [
  { productId: '00000000-0000-4000-8000-0000000000a1', productName: 'Guantes de nitrilo', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a2', productName: 'Desinfectante 1 gal', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a3', productName: 'Limpieza profunda', itemType: 'SERVICE' },
  { productId: '00000000-0000-4000-8000-0000000000a4', productName: 'Mascarillas KN95', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a5', productName: 'Toallas de papel', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a6', productName: 'Fumigación', itemType: 'SERVICE' },
  { productId: '00000000-0000-4000-8000-0000000000a7', productName: 'Jabón líquido 1 gal', itemType: 'PRODUCT' },
  { productId: '00000000-0000-4000-8000-0000000000a8', productName: 'Bolsas de basura', itemType: 'PRODUCT' },
]
/** Peso de cada producto en las ventas: 8, 7, …, 1 de 36 partes. */
const WEIGHT_TOTAL = BigInt((PRODUCTS.length * (PRODUCTS.length + 1)) / 2)

const sum = (list: readonly string[]) => addMoney('0.00', ...list)

type Options = { latencyMs?: number; now?: () => Date }

export function createAnalyticsHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date() }: Options = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/analytics`
  const withRange = (handler: (range: Range, url: URL) => Response) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const range = rangeOf(url, todayIso(now()))
      return 'from' in range ? handler(range as Range, url) : range
    }
  return [
    http.get(`${base}/summary`, withRange((range) => {
      const sales = salesOf(range)
      const purchases = purchasesOf(range)
      const total = sum(sales.map((d) => d.total))
      const count = sales.reduce((n, d) => n + d.count, 0)
      const byType = (type: string) => sum(purchases.filter((p) => p.type === type).map((p) => p.total))
      const purchaseTotal = sum(purchases.map((p) => p.total))
      return respond(200, true, 'OK', {
        range,
        sales: {
          count, subtotal: total, discount: '0.00', itbis: '0.00', total,
          cash: sum(sales.map((d) => d.cash)), credit: sum(sales.map((d) => d.credit)), averageTicket: averageOf(total, count),
        },
        purchases: {
          count: purchases.reduce((n, p) => n + p.count, 0), total: purchaseTotal,
          purchases: byType('PURCHASE'), expenses: byType('EXPENSE'), assets: byType('ASSET'),
        },
        net: subtractMoney(total, purchaseTotal),
      })
    })),
    http.get(`${base}/sales/daily`, withRange((range) => respond(200, true, 'OK', { range, days: salesOf(range) }))),
    http.get(`${base}/sales/projection`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respond(200, true, 'OK', projectionOf(todayIso(now())))
    }),
    http.get(`${base}/alerts`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respond(200, true, 'OK', alertsOf(companyId, todayIso(now())))
    }),
    http.get(`${base}/purchases/daily`, withRange((range) => respond(200, true, 'OK', { range, days: purchasesOf(range) }))),
    http.get(`${base}/products/top`, withRange((range, url) => {
      const errors: string[] = []
      const limit = queryInt(url, 'limit', 0, 50, 10, errors) || 10
      const itemType = enumParam(url, 'itemType', ITEM_TYPES, errors)
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
      const salesCents = salesOf(range).reduce((n, d) => n + toCents(d.total), 0n)
      const products = PRODUCTS.filter((p) => !itemType || p.itemType === itemType).map((p, i) => ({
        ...p, quantity: String(salesOf(range).length * (PRODUCTS.length - i)),
        total: fromCents((salesCents * BigInt(PRODUCTS.length - i)) / WEIGHT_TOTAL),
      })).filter((p) => p.quantity !== '0').slice(0, limit)
      return respond(200, true, 'OK', { range, products })
    })),
  ]
}
