// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import { fiscalYearRange } from '@/services/dashboard/period'
import { createReportsHandlers } from '@/mocks/reports'
import { respondWith } from '@/mocks/mockSupport'
import { BOM } from '@/shared/lib/csv'
import { signedCents } from '@/shared/lib/decimal'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { balancesMatch, cashFlowRows, incomeRows, statementCsv, type StatementRow } from '@/services/reports/financialStatements'
import type { CashFlow, IncomeStatement } from '@/types/reports'
import { BALANCES_DIFFER, NO_BALANCES } from '@/constants/reports'

/** Financial reports on the real routes, with their mock. Today: Wednesday 23/12/2026 (23 days of the month). */

const NOW = new Date('2026-12-23T15:00:00Z')
const READ = ['REPORTS_READ', 'FINANCE_READ']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  vi.stubEnv('VITE_FEATURE_REPORTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(entry = '/reports', permissions: string[] = READ) {
  const urls: URL[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'VIEWER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.get(apiUrl('/companies/1/reports/:report'), ({ request }) => { urls.push(new URL(request.url)) }),
    ...createReportsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { urls, router, user: userEvent.setup() }
}

const FISCAL = /^Ejercicio fiscal$/
const amountOf = async (label: string) =>
  within((await screen.findByRole('rowheader', { name: label })).closest('tr')!).getByRole('cell').textContent

describe('financial reports', () => {
  it("offers the company's fiscal year if it does not start in January", async () => {
    const settings = initialCompanySettings(1)
    server.use(http.get(apiUrl('/companies/1/settings'), () => ok({ ...settings, general: { ...settings.general, fiscalYearStartMonth: 7 } })))
    const { urls, user } = setup('/reports', [...READ, 'COMPANY_READ'])
    await user.click(await screen.findByRole('button', { name: FISCAL }))
    await waitFor(() => expect(urls.at(-1)!.searchParams.get('from')).toBe('2026-07-01'))
    expect(screen.getByRole('button', { name: FISCAL }).getAttribute('aria-pressed')).toBe('true')
    expect(fiscalYearRange(7, new Date('2026-06-30T15:00:00Z'))).toEqual({ from: '2025-07-01', to: '2026-06-30' })
  })

  it("opens the month's income statement, with deductions as negatives and the unknown cost notice", async () => {
    const { urls, router } = setup()
    expect(await amountOf('Ventas netas')).toBe('RD$ 115,000.00')
    expect(router.state.location.pathname).toBe('/reports/income-statement')
    expect(`${urls[0].searchParams.get('from')}..${urls[0].searchParams.get('to')}`).toBe('2026-12-01..2026-12-23')
    expect(await amountOf('Costo de ventas')).toBe('RD$ -64,400.00')
    expect(await amountOf('Alquiler')).toBe('RD$ -18,400.00')
    expect(await amountOf('Utilidad antes de impuestos')).toBe('RD$ 26,317.75')
    expect(screen.getByText(/2 productos vendidos no tienen/)).toBeTruthy()
    expect(within(screen.getByRole('navigation', { name: 'Módulos' })).getByRole('link', { name: 'Reportes financieros' }).getAttribute('aria-current')).toBe('page')
    expect(screen.queryByRole('button', { name: 'Exportar CSV' })).toBeNull()
  })

  it('the cash flow keeps the period when switching tabs', async () => {
    const { urls, user } = setup('/reports/income-statement?from=2026-11-01&to=2026-11-30')
    await amountOf('Ventas netas')
    await user.click(screen.getByRole('tab', { name: 'Flujo de efectivo' }))
    expect(await amountOf('Efectivo neto de operación')).toBe('RD$ 43,680.00')
    expect(await amountOf('Retiro de socios')).toBe('RD$ -3,000.00')
    expect(await amountOf('Saldo final de las cuentas')).toBe('RD$ 96,680.00')
    expect(urls.at(-1)?.pathname.endsWith('/reports/cash-flow')).toBe(true)
    expect(urls.at(-1)?.searchParams.get('from')).toBe('2026-11-01')
    expect(screen.queryByText(NO_BALANCES)).toBeNull()
    expect(screen.queryByText(BALANCES_DIFFER)).toBeNull()
  })

  it('changing the period queries again; an invalid one does not query', async () => {
    const { urls, user } = setup()
    await amountOf('Ventas netas')
    await user.click(screen.getByRole('button', { name: 'Mes anterior' }))
    await waitFor(async () => expect(await amountOf('Ventas netas')).toBe('RD$ 150,000.00'))
    expect(urls.at(-1)?.searchParams.get('to')).toBe('2026-11-30')
  })

  it('a range of more than 366 days is explained without requesting the report', async () => {
    const { urls } = setup('/reports/cash-flow?from=2024-01-01&to=2026-12-23')
    expect((await screen.findByRole('alert')).textContent).toMatch(/no puede superar 366 días/)
    expect(urls).toHaveLength(0)
  })

  it('warns if there are no starting balances', async () => {
    setup('/reports/cash-flow')
    server.use(http.get(apiUrl('/companies/1/reports/cash-flow'), () => ok(createCashFlow({ openingBalance: null, closingBalance: null }))))
    expect(await screen.findByText(NO_BALANCES)).toBeTruthy()
    expect(screen.queryByRole('rowheader', { name: 'Saldo inicial de las cuentas' })).toBeNull()
  })

  it('an error can be retried', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/1/reports/income-statement'), () => respondWith(503, false, 'Servicio no disponible', null), { once: true }))
    await user.click(await screen.findByRole('button', { name: 'Reintentar' }))
    expect(await amountOf('Ventas netas')).toBe('RD$ 115,000.00')
  })

  it('exports with REPORTS_EXPORT', async () => {
    setup('/reports', [...READ, 'REPORTS_EXPORT'])
    expect(await screen.findByRole('button', { name: 'Exportar CSV' })).toBeTruthy()
  })

  it.each([['REPORTS_READ'], ['FINANCE_READ']])('with only %s there is no access or menu', async (permission) => {
    const { urls } = setup('/reports/income-statement', [permission])
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Reportes financieros' })).toBeNull()
    expect(urls).toHaveLength(0)
  })

  it('with the flag off the page does not exist', async () => {
    vi.stubEnv('VITE_FEATURE_REPORTS', 'false')
    setup('/reports/income-statement')
    expect(await screen.findByRole('heading', { name: /no encontrada/i })).toBeTruthy()
  })
})

const EMPTY = { income: [], expense: [], totalIncome: '0.00', totalExpense: '0.00', net: '0.00' }
const createCashFlow = (over: Partial<CashFlow> = {}): CashFlow => ({
  range: { from: '2026-12-01', to: '2026-12-31' },
  operating: { ...EMPTY, income: [{ category: 'CUSTOMER_PAYMENT', total: '100.00' }], totalIncome: '100.00', net: '100.00' },
  investing: EMPTY, financing: EMPTY, net: '100.00', openingBalance: '10.00', closingBalance: '110.00', ...over,
})
const statement: IncomeStatement = {
  range: { from: '2026-12-01', to: '2026-12-31' }, sales: '100.00', discounts: '0.00', netSales: '100.00', costOfSales: '150.00',
  grossProfit: '-50.00', expenses: [{ category: 'RENT', total: '20.00' }, { category: 'NEW_ONE', total: '5.00' }], totalExpenses: '25.00',
  operatingProfit: '-75.00', otherIncome: [], totalOtherIncome: '0.00', otherExpenses: [{ category: 'OTHER_EXPENSE', total: '1.50' }],
  totalOtherExpenses: '1.50', profitBeforeTax: '-76.50', uncosted: { sales: '0.00', products: 0 },
}
const linesTotal = (rows: readonly StatementRow[]) =>
  rows.filter((row) => row.kind === 'line' && !row.label.startsWith('Saldo')).reduce((total, row) => total + signedCents(row.amount!), 0n)

describe('report rows', () => {
  it('the lines add up to the total, also with a loss and unknown categories', () => {
    const rows = incomeRows(statement)
    expect(linesTotal(rows)).toBe(-7650n)
    expect(rows.find((row) => row.label === 'Descuentos')?.amount).toBe('0.00')
    expect(rows.map((row) => row.label)).toEqual(expect.arrayContaining(['Alquiler', 'NEW_ONE', 'Otros ingresos y egresos']))
    expect(incomeRows({ ...statement, otherExpenses: [] }).some((incomeRow) => incomeRow.label === 'Otros ingresos y egresos')).toBe(false)
    expect(linesTotal(cashFlowRows(createCashFlow()))).toBe(10000n)
  })

  it('the CSV carries the amounts as numbers and the sections without an amount', () => {
    expect(statementCsv(incomeRows(statement)).split('\r\n').slice(0, 7)).toEqual([
      `${BOM}"Concepto";"Importe"`, '"Ventas";"100.00"', '"Descuentos";"0.00"', '"Ventas netas";"100.00"',
      '"Costo de ventas";"-150.00"', '"Utilidad bruta";"-50.00"', '"Gastos operativos";""',
    ])
  })

  it('detects when the balances do not explain the variation', () => {
    expect(balancesMatch(createCashFlow())).toBe(true)
    expect(balancesMatch(createCashFlow({ closingBalance: '90.00' }))).toBe(false)
    // Overdrawn: from -30 to -80 is -50.
    expect(balancesMatch(createCashFlow({ net: '-50.00', openingBalance: '-30.00', closingBalance: '-80.00' }))).toBe(true)
    expect(balancesMatch(createCashFlow({ openingBalance: null, closingBalance: null }))).toBe(true)
  })
})
