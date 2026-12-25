import { delay, http } from 'msw'
import {
  PAYMENT_CONDITIONS, PAYMENT_STATUSES, SALES_SORTS, type PaymentCondition, type ReceiptType, type Sale, type SalesSummary,
} from '@/features/sales/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { findMockCustomer } from './customers'
import { companyOf, dateParam, enumParam, fold, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond } from './support'

/**
 * Backend simulado de ventas (contrato propuesto en src/features/sales/api/contract.md): para los tests (MSW en Node)
 * y, con VITE_MOCK_SALES, en el navegador. Solo lectura y **autónomo**: 30 facturas emitidas propias (`FAC-95xxxx`, que
 * no existen en `/invoices`) en los últimos 3 meses, con los clientes del mock de clientes. Ningún borrador.
 *
 * "Hoy" sale de `now` (inyectable): las fechas se calculan respecto de él para que los tests sean deterministas.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const SALES_SEED = 30

type Seed = { customer: number; daysAgo: number; total: string; condition: PaymentCondition; paid: 'all' | 'none' | 'half' }

/**
 * Clientes del mock: 0 Sarai Rodríguez, 1 Joan Manuel Vásquez, 2 Ángel Manuel Francis Santana, 3 Ana Pérez 1,
 * 4 Farmacia 2 y 5 Carmen Báez 3. Las de contado están cobradas; las de crédito, pagadas, pendientes o parciales.
 */
const TOTALS = ['18500.00', '4130.00', '11505.00', '3835.00', '49560.00', '37760.00', '5900.00', '21830.00', '1475.00', '9440.00',
  '16240.00', '2950.00', '7316.50', '12980.00', '826.00', '3304.00', '27140.00', '590.00', '8850.00', '15930.00',
  '1180.00', '6372.00', '44250.00', '2360.00', '10030.00', '4720.00', '19470.00', '767.00', '13570.00', '5015.00']
const CREDIT_PAID = ['none', 'half', 'all'] as const

const SEED: readonly Seed[] = TOTALS.map((total, i) => {
  const condition: PaymentCondition = i % 3 === 0 ? 'CASH' : 'CREDIT'
  return {
    customer: (i * 5) % 6, daysAgo: i * 3, total, condition,
    paid: condition === 'CASH' ? 'all' : CREDIT_PAID[i % CREDIT_PAID.length],
  }
})

const pad = (n: number, width: number) => String(n).padStart(width, '0')
const customerIdOf = (companyId: number, index: number) => `00000000-0000-4000-9000-${pad(companyId, 4)}${pad(index, 8)}`
export const saleIdOf = (companyId: number, i: number) => `00000000-0000-4000-a500-${pad(companyId, 4)}${pad(i, 8)}`

const store = new Map<number, Sale[]>()

function seed(companyId: number, today: string): Sale[] {
  return SEED.map((row, i) => {
    const receiptType: ReceiptType = i % 2 === 0 ? 'CONSUMIDOR_FINAL' : 'CREDITO_FISCAL'
    const collected = row.paid === 'all' ? row.total : row.paid === 'half' ? fromCents(toCents(row.total) / 2n) : '0.00'
    const balance = subtractMoney(row.total, collected)
    const customerId = customerIdOf(companyId, row.customer)
    return {
      invoiceId: saleIdOf(companyId, i), number: `FAC-95${pad(i + 1, 4)}`,
      ncf: `${receiptType === 'CREDITO_FISCAL' ? 'B01' : 'B02'}${pad(95_000 + i + 1, 8)}`, receiptType,
      customerId, customerName: findMockCustomer(companyId, customerId)?.fullName ?? 'Cliente',
      issueDate: addDays(today, -row.daysAgo), paymentCondition: row.condition, total: row.total, credited: '0.00', collected, balance,
      paymentStatus: toCents(balance) === 0n ? 'PAID' : collected === '0.00' ? 'PENDING' : 'PARTIAL',
    }
  })
}

function companySales(companyId: number, today: string): Sale[] {
  let current = store.get(companyId)
  if (!current) {
    current = seed(companyId, today)
    store.set(companyId, current)
  }
  return current
}

/** Vacía la memoria (entre tests). */
export function resetSalesMock(): void {
  store.clear()
}

/** `total / count` con HALF_UP a 2 decimales (centavos enteros); `"0.00"` sin ventas. */
export function averageOf(total: string, count: number): string {
  if (count === 0) return '0.00'
  const cents = toCents(total)
  const n = BigInt(count)
  return fromCents((cents * 2n + n) / (n * 2n))
}

export function summaryOf(rows: readonly Sale[]): SalesSummary {
  const sum = (list: readonly Sale[], field: 'total' | 'balance') => addMoney(...list.map((s) => s[field]))
  const total = sum(rows, 'total')
  return {
    total, cash: sum(rows.filter((s) => s.paymentCondition === 'CASH'), 'total'),
    credit: sum(rows.filter((s) => s.paymentCondition === 'CREDIT'), 'total'),
    count: rows.length, averageTicket: averageOf(total, rows.length), outstanding: sum(rows, 'balance'),
  }
}

const matches = (s: Sale, search: string) => [s.number, s.ncf, s.customerName].some((v) => fold(v).includes(fold(search)))

type Options = { latencyMs?: number; now?: () => Date; extra?: number }

/** `extra` agrega ventas de contado de RD$ 100.00 hoy (para probar paginación y el límite de la exportación). */
export function createSalesHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), extra = 0 }: Options = {}) {
  return [
    http.get(`${apiBaseUrl}/companies/:companyId/sales`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const today = todayIso(now())
      const url = new URL(request.url)
      const errors: string[] = []
      const search = (url.searchParams.get('search') ?? '').trim()
      if (search.length > 100) errors.push('search: No debe superar 100 caracteres')
      const paymentCondition = enumParam(url, 'paymentCondition', PAYMENT_CONDITIONS, errors)
      const paymentStatus = enumParam(url, 'paymentStatus', PAYMENT_STATUSES, errors)
      const sort = enumParam(url, 'sort', SALES_SORTS, errors) ?? '-issueDate'
      const customerId = url.searchParams.get('customerId') ?? undefined
      if (customerId !== undefined && !UUID.test(customerId)) errors.push('customerId: Debe ser un UUID')
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))

      const base = companySales(companyId, today)
      const all = extra > 0
        ? [...base, ...Array.from({ length: extra }, (_, k): Sale => ({
            ...base[0], invoiceId: saleIdOf(companyId, SALES_SEED + k), number: `FAC-96${pad(k + 1, 4)}`, issueDate: today,
            paymentCondition: 'CASH', total: '100.00', credited: '0.00', collected: '100.00', balance: '0.00', paymentStatus: 'PAID',
          }))]
        : base
      const matching = all.filter((s) => (!search || matches(s, search))
        && (!from || s.issueDate >= from) && (!to || s.issueDate <= to)
        && (!paymentCondition || s.paymentCondition === paymentCondition)
        && (!paymentStatus || s.paymentStatus === paymentStatus)
        && (!customerId || s.customerId === customerId))
      const compare = {
        '-issueDate': (a: Sale, b: Sale) => b.issueDate.localeCompare(a.issueDate),
        issueDate: (a: Sale, b: Sale) => a.issueDate.localeCompare(b.issueDate),
        '-total': (a: Sale, b: Sale) => Number(toCents(b.total) - toCents(a.total)),
      }[sort]
      const sorted = [...matching].sort((a, b) => compare(a, b) || b.number.localeCompare(a.number))
      return respond(200, true, 'Ventas obtenidas', {
        items: sorted.slice(page * size, (page + 1) * size),
        page, size, totalElements: sorted.length, totalPages: Math.ceil(sorted.length / size),
        summary: summaryOf(matching),
      })
    }),
    http.get(`${apiBaseUrl}/companies/:companyId/sales/:invoiceId`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companySales(companyId, todayIso(now())).find((s) => s.invoiceId === params.invoiceId)
      return found ? respond(200, true, 'Venta obtenida', found) : respond(404, false, NOT_FOUND, null)
    }),
  ]
}
