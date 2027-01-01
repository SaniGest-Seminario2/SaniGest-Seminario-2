import { delay, http } from 'msw'
import { daysBetween, MAX_RANGE_DAYS } from '@/services/dashboard/period'
import type { CashFlow, CashFlowActivity, IncomeStatement, MovementTotal, ReportRange } from '@/types/reports'
import { apiBaseUrl } from '@/shared/config/env'
import { addMoney, fromCents, signedCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { companyOf, dateParam, MOCK_LATENCY_MS, respondWith } from './mockSupport'

/**
 * Simulated financial reports backend (the backend's docs/report-api.md). Deterministic data: each figure is a fixed
 * amount per day of the range. Standalone: it does not match the other mocks.
 */

const addSigned = (...amounts: string[]) => fromCents(amounts.reduce((total, amount) => total + signedCents(amount), 0n))
const sumAmounts = (list: readonly { total: string }[]) => addMoney('0.00', ...list.map((column) => column.total))

function incomeStatement(range: ReportRange, perDay: (amount: string) => string): IncomeStatement {
  const sales = perDay('5200.00')
  const discounts = perDay('200.00')
  const costOfSales = perDay('2800.00')
  const expenses = [{ category: 'RENT', total: perDay('800.00') }, { category: 'ELECTRICITY', total: perDay('250.50') }]
  const otherIncome: MovementTotal[] = [{ category: 'BANK_INTEREST', total: perDay('10.00') }]
  const otherExpenses: MovementTotal[] = [{ category: 'BANK_FEES', total: perDay('15.25') }]
  const netSales = subtractMoney(sales, discounts)
  const grossProfit = subtractMoney(netSales, costOfSales)
  const operatingProfit = subtractMoney(grossProfit, sumAmounts(expenses))
  return {
    range, sales, discounts, netSales, costOfSales, grossProfit, expenses, totalExpenses: sumAmounts(expenses), operatingProfit,
    otherIncome, totalOtherIncome: sumAmounts(otherIncome), otherExpenses, totalOtherExpenses: sumAmounts(otherExpenses),
    profitBeforeTax: subtractMoney(addMoney(operatingProfit, sumAmounts(otherIncome)), sumAmounts(otherExpenses)),
    uncosted: { sales: perDay('120.00'), products: 2 },
  }
}

const createActivity = (income: MovementTotal[], expense: MovementTotal[]): CashFlowActivity => ({
  income, expense, totalIncome: sumAmounts(income), totalExpense: sumAmounts(expense), net: subtractMoney(sumAmounts(income), sumAmounts(expense)),
})

function cashFlow(range: ReportRange, perDay: (amount: string) => string): CashFlow {
  const operating = createActivity(
    [{ category: 'CUSTOMER_PAYMENT', total: perDay('3100.00') }, { category: 'CASH_SALE', total: perDay('1900.00') }],
    [{ category: 'GOODS_PURCHASE', total: perDay('2600.00') }, { category: 'RENT', total: perDay('944.00') }],
  )
  const investing = createActivity([], [{ category: 'FURNITURE', total: perDay('300.00') }])
  const financing = createActivity([{ category: 'LOAN_RECEIVED', total: perDay('500.00') }], [{ category: 'OWNER_WITHDRAWAL', total: perDay('100.00') }])
  const net = addSigned(operating.net, investing.net, financing.net)
  return { range, operating, investing, financing, net, openingBalance: '50000.00', closingBalance: addSigned('50000.00', net) }
}

export function createReportsHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/reports`
  const handleReport = (build: (range: ReportRange, perDay: (amount: string) => string) => IncomeStatement | CashFlow) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (!from && errors.length === 0) errors.push('from: Es obligatorio')
      if (!to && errors.length === 0) errors.push('to: Es obligatorio')
      if (from && to && from > to) errors.push('from: No puede ser posterior a to')
      if (!from || !to || errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
      const days = daysBetween(from, to)
      if (days > MAX_RANGE_DAYS) return respondWith(400, false, 'Error de validación', `El rango no puede superar ${MAX_RANGE_DAYS} días`)
      return respondWith(200, true, 'OK', build({ from, to }, (amount) => fromCents(toCents(amount) * BigInt(days))))
    }
  return [http.get(`${base}/income-statement`, handleReport(incomeStatement)), http.get(`${base}/cash-flow`, handleReport(cashFlow))]
}
