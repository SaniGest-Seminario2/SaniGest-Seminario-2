import { delay, http } from 'msw'
import {
  PAYMENT_CONDITIONS, PAYMENT_STATUSES, SALES_SORTS, type PaymentCondition, type ReceiptType, type Sale, type SalesSummary,
} from '@/types/sales'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { findMockCustomer } from './customers'
import { companyOf, dateParam, enumParam, normalizeText, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith } from './mockSupport'

/**
 * Simulated sales backend (contract proposed in src/apis/sales/contract.md): for the tests (MSW in Node) and,
 * with VITE_MOCK_SALES, in the browser. Read-only and **standalone**: 30 issued invoices of its own (`FAC-95xxxx`,
 * which do not exist in `/invoices`) in the last 3 months, with the customers of the customer mock. No drafts.
 *
 * "Today" comes from `now` (injectable): the dates are calculated relative to it so that the tests are deterministic.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const SALES_SEED = 30

type SaleSeed = { customer: number; daysAgo: number; total: string; condition: PaymentCondition; paid: 'all' | 'none' | 'half' }

/**
 * Customers of the mock: 0 Sarai Rodríguez, 1 Joan Manuel Vásquez, 2 Ángel Manuel Francis Santana, 3 Ana Pérez 1,
 * 4 Farmacia 2 and 5 Carmen Báez 3. The cash ones are collected; the credit ones, paid, outstanding or partial.
 */
const TOTALS = ['18500.00', '4130.00', '11505.00', '3835.00', '49560.00', '37760.00', '5900.00', '21830.00', '1475.00', '9440.00',
  '16240.00', '2950.00', '7316.50', '12980.00', '826.00', '3304.00', '27140.00', '590.00', '8850.00', '15930.00',
  '1180.00', '6372.00', '44250.00', '2360.00', '10030.00', '4720.00', '19470.00', '767.00', '13570.00', '5015.00']
const CREDIT_PAID = ['none', 'half', 'all'] as const

const SEED: readonly SaleSeed[] = TOTALS.map((total, index) => {
  const condition: PaymentCondition = index % 3 === 0 ? 'CASH' : 'CREDIT'
  return {
    customer: (index * 5) % 6, daysAgo: index * 3, total, condition,
    paid: condition === 'CASH' ? 'all' : CREDIT_PAID[index % CREDIT_PAID.length],
  }
})

const padNumber = (count: number, width: number) => String(count).padStart(width, '0')
const customerIdOf = (companyId: number, index: number) => `00000000-0000-4000-9000-${padNumber(companyId, 4)}${padNumber(index, 8)}`
export const saleIdOf = (companyId: number, index: number) => `00000000-0000-4000-a500-${padNumber(companyId, 4)}${padNumber(index, 8)}`

const store = new Map<number, Sale[]>()

function seedStore(companyId: number, today: string): Sale[] {
  return SEED.map((row, index) => {
    const receiptType: ReceiptType = index % 2 === 0 ? 'CONSUMIDOR_FINAL' : 'CREDITO_FISCAL'
    const collected = row.paid === 'all' ? row.total : row.paid === 'half' ? fromCents(toCents(row.total) / 2n) : '0.00'
    const balance = subtractMoney(row.total, collected)
    const customerId = customerIdOf(companyId, row.customer)
    return {
      invoiceId: saleIdOf(companyId, index), number: `FAC-95${padNumber(index + 1, 4)}`,
      ncf: `${receiptType === 'CREDITO_FISCAL' ? 'B01' : 'B02'}${padNumber(95_000 + index + 1, 8)}`, receiptType,
      customerId, customerName: findMockCustomer(companyId, customerId)?.fullName ?? 'Cliente',
      issueDate: addDays(today, -row.daysAgo), paymentCondition: row.condition, total: row.total, credited: '0.00', collected, balance,
      paymentStatus: toCents(balance) === 0n ? 'PAID' : collected === '0.00' ? 'PENDING' : 'PARTIAL',
    }
  })
}

function companySales(companyId: number, today: string): Sale[] {
  let current = store.get(companyId)
  if (!current) {
    current = seedStore(companyId, today)
    store.set(companyId, current)
  }
  return current
}

/** Empties the memory (between tests). */
export function resetSalesMock(): void {
  store.clear()
}

/** `total / count` with HALF_UP to 2 decimals (whole cents); `"0.00"` without sales. */
export function averageOf(total: string, count: number): string {
  if (count === 0) return '0.00'
  const cents = toCents(total)
  const units = BigInt(count)
  return fromCents((cents * 2n + units) / (units * 2n))
}

export function summaryOf(rows: readonly Sale[]): SalesSummary {
  const sumAmounts = (list: readonly Sale[], field: 'total' | 'balance') => addMoney(...list.map((sale) => sale[field]))
  const total = sumAmounts(rows, 'total')
  return {
    total, cash: sumAmounts(rows.filter((row) => row.paymentCondition === 'CASH'), 'total'),
    credit: sumAmounts(rows.filter((row) => row.paymentCondition === 'CREDIT'), 'total'),
    count: rows.length, averageTicket: averageOf(total, rows.length), outstanding: sumAmounts(rows, 'balance'),
  }
}

const matchesSearch = (sale: Sale, search: string) => [sale.number, sale.ncf, sale.customerName].some((value) => normalizeText(value).includes(normalizeText(search)))

type SalesHandlerOptions = { latencyMs?: number; now?: () => Date; extra?: number }

/** `extra` adds cash sales of RD$ 100.00 today (to test pagination and the export's limit). */
export function createSalesHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), extra = 0 }: SalesHandlerOptions = {}) {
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
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))

      const base = companySales(companyId, today)
      const all = extra > 0
        ? [...base, ...Array.from({ length: extra }, (_, key): Sale => ({
            ...base[0], invoiceId: saleIdOf(companyId, SALES_SEED + key), number: `FAC-96${padNumber(key + 1, 4)}`, issueDate: today,
            paymentCondition: 'CASH', total: '100.00', credited: '0.00', collected: '100.00', balance: '0.00', paymentStatus: 'PAID',
          }))]
        : base
      const matching = all.filter((sale) => (!search || matchesSearch(sale, search))
        && (!from || sale.issueDate >= from) && (!to || sale.issueDate <= to)
        && (!paymentCondition || sale.paymentCondition === paymentCondition)
        && (!paymentStatus || sale.paymentStatus === paymentStatus)
        && (!customerId || sale.customerId === customerId))
      const compare = {
        '-issueDate': (left: Sale, right: Sale) => right.issueDate.localeCompare(left.issueDate),
        issueDate: (left: Sale, right: Sale) => left.issueDate.localeCompare(right.issueDate),
        '-total': (left: Sale, right: Sale) => Number(toCents(right.total) - toCents(left.total)),
      }[sort]
      const sorted = [...matching].sort((left, right) => compare(left, right) || right.number.localeCompare(left.number))
      return respondWith(200, true, 'Ventas obtenidas', {
        items: sorted.slice(page * size, (page + 1) * size),
        page, size, totalElements: sorted.length, totalPages: Math.ceil(sorted.length / size),
        summary: summaryOf(matching),
      })
    }),
    http.get(`${apiBaseUrl}/companies/:companyId/sales/:invoiceId`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companySales(companyId, todayIso(now())).find((companySale) => companySale.invoiceId === params.invoiceId)
      return found ? respondWith(200, true, 'Venta obtenida', found) : respondWith(404, false, NOT_FOUND, null)
    }),
  ]
}
