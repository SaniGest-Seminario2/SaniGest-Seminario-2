import { delay, http } from 'msw'
import { daysBetween, MAX_RANGE_DAYS } from '@/features/dashboard/model/period'
import type { CashFlow, CashFlowActivity, CategoryTotal, IncomeStatement, ReportRange } from '@/features/reports/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { addMoney, fromCents, signedCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { companyOf, dateParam, MOCK_LATENCY_MS, respond } from './support'

/**
 * Backend simulado de los reportes financieros (docs/report-api.md del backend). Datos deterministas: cada cifra es un
 * importe fijo por día del rango. Autónomo: no coincide con los demás mocks.
 */

const addSigned = (...amounts: string[]) => fromCents(amounts.reduce((n, a) => n + signedCents(a), 0n))
const sum = (list: readonly CategoryTotal[]) => addMoney('0.00', ...list.map((c) => c.total))

function incomeStatement(range: ReportRange, perDay: (amount: string) => string): IncomeStatement {
  const sales = perDay('5200.00')
  const discounts = perDay('200.00')
  const costOfSales = perDay('2800.00')
  const expenses = [{ category: 'RENT', total: perDay('800.00') }, { category: 'ELECTRICITY', total: perDay('250.50') }]
  const otherIncome = [{ category: 'Intereses bancarios', total: perDay('10.00') }]
  const otherExpenses = [{ category: 'Comisiones bancarias', total: perDay('15.25') }]
  const netSales = subtractMoney(sales, discounts)
  const grossProfit = subtractMoney(netSales, costOfSales)
  const operatingProfit = subtractMoney(grossProfit, sum(expenses))
  return {
    range, sales, discounts, netSales, costOfSales, grossProfit, expenses, totalExpenses: sum(expenses), operatingProfit,
    otherIncome, totalOtherIncome: sum(otherIncome), otherExpenses, totalOtherExpenses: sum(otherExpenses),
    profitBeforeTax: subtractMoney(addMoney(operatingProfit, sum(otherIncome)), sum(otherExpenses)),
    uncosted: { sales: perDay('120.00'), products: 2 },
  }
}

const activity = (income: CategoryTotal[], expense: CategoryTotal[]): CashFlowActivity => ({
  income, expense, totalIncome: sum(income), totalExpense: sum(expense), net: subtractMoney(sum(income), sum(expense)),
})

function cashFlow(range: ReportRange, perDay: (amount: string) => string): CashFlow {
  const operating = activity(
    [{ category: 'Cobros de clientes', total: perDay('3100.00') }, { category: 'Ventas de contado', total: perDay('1900.00') }],
    [{ category: 'Compras de mercancía', total: perDay('2600.00') }, { category: 'Alquiler', total: perDay('944.00') }],
  )
  const investing = activity([], [{ category: 'Mobiliario', total: perDay('300.00') }])
  const financing = activity([{ category: 'Préstamo recibido', total: perDay('500.00') }], [{ category: 'Retiro de socios', total: perDay('100.00') }])
  const net = addSigned(operating.net, investing.net, financing.net)
  return { range, operating, investing, financing, net, openingBalance: '50000.00', closingBalance: addSigned('50000.00', net) }
}

export function createReportsHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const base = `${apiBaseUrl}/companies/:companyId/reports`
  const report = (build: (range: ReportRange, perDay: (amount: string) => string) => IncomeStatement | CashFlow) =>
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
      if (!from || !to || errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
      const days = daysBetween(from, to)
      if (days > MAX_RANGE_DAYS) return respond(400, false, 'Error de validación', `El rango no puede superar ${MAX_RANGE_DAYS} días`)
      return respond(200, true, 'OK', build({ from, to }, (amount) => fromCents(toCents(amount) * BigInt(days))))
    }
  return [http.get(`${base}/income-statement`, report(incomeStatement)), http.get(`${base}/cash-flow`, report(cashFlow))]
}
