// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { initialCompanySettings } from '@/features/company-settings/support/companySettingsBackend'
import { fiscalYearRange } from '@/features/dashboard/model/period'
import { createReportsHandlers } from '@/mocks/reports'
import { respond } from '@/mocks/support'
import { BOM } from '@/shared/lib/csv'
import { signedCents } from '@/shared/lib/decimal'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { balancesMatch, cashFlowRows, incomeRows, statementCsv, type StatementRow } from './model/statement'
import type { CashFlow, IncomeStatement } from './model/types'
import { BALANCES_DIFFER, NO_BALANCES } from './ReportsPage'

/** Reportes financieros sobre las rutas reales, con su mock. Hoy: miércoles 23/12/2026 (23 días de mes). */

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
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'VIEWER', membershipStatus: 'ACTIVE', joinedAt: null },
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

describe('reportes financieros', () => {
  it('ofrece el ejercicio fiscal de la empresa si no empieza en enero', async () => {
    const settings = initialCompanySettings(1)
    server.use(http.get(apiUrl('/companies/1/settings'), () => ok({ ...settings, general: { ...settings.general, fiscalYearStartMonth: 7 } })))
    const { urls, user } = setup('/reports', [...READ, 'COMPANY_SETTINGS_READ'])
    await user.click(await screen.findByRole('button', { name: FISCAL }))
    await waitFor(() => expect(urls.at(-1)!.searchParams.get('from')).toBe('2026-07-01'))
    expect(screen.getByRole('button', { name: FISCAL }).getAttribute('aria-pressed')).toBe('true')
    expect(fiscalYearRange(7, new Date('2026-06-30T15:00:00Z'))).toEqual({ from: '2025-07-01', to: '2026-06-30' })
  })

  it('abre el estado de resultados del mes, con lo que resta en negativo y el aviso de costo desconocido', async () => {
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

  it('el flujo de efectivo conserva el período al cambiar de pestaña', async () => {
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

  it('cambiar el período vuelve a consultar; uno inválido no consulta', async () => {
    const { urls, user } = setup()
    await amountOf('Ventas netas')
    await user.click(screen.getByRole('button', { name: 'Mes anterior' }))
    await waitFor(async () => expect(await amountOf('Ventas netas')).toBe('RD$ 150,000.00'))
    expect(urls.at(-1)?.searchParams.get('to')).toBe('2026-11-30')
  })

  it('un rango de más de 366 días se explica sin pedir el reporte', async () => {
    const { urls } = setup('/reports/cash-flow?from=2024-01-01&to=2026-12-23')
    expect((await screen.findByRole('alert')).textContent).toMatch(/no puede superar 366 días/)
    expect(urls).toHaveLength(0)
  })

  it('avisa si no hay saldos de partida', async () => {
    setup('/reports/cash-flow')
    server.use(http.get(apiUrl('/companies/1/reports/cash-flow'), () => ok(flow({ openingBalance: null, closingBalance: null }))))
    expect(await screen.findByText(NO_BALANCES)).toBeTruthy()
    expect(screen.queryByRole('rowheader', { name: 'Saldo inicial de las cuentas' })).toBeNull()
  })

  it('un error se puede reintentar', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/1/reports/income-statement'), () => respond(503, false, 'Servicio no disponible', null), { once: true }))
    await user.click(await screen.findByRole('button', { name: 'Reintentar' }))
    expect(await amountOf('Ventas netas')).toBe('RD$ 115,000.00')
  })

  it('exporta con REPORTS_EXPORT', async () => {
    setup('/reports', [...READ, 'REPORTS_EXPORT'])
    expect(await screen.findByRole('button', { name: 'Exportar CSV' })).toBeTruthy()
  })

  it.each([['REPORTS_READ'], ['FINANCE_READ']])('solo con %s no hay acceso ni menú', async (permission) => {
    const { urls } = setup('/reports/income-statement', [permission])
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Reportes financieros' })).toBeNull()
    expect(urls).toHaveLength(0)
  })

  it('con el flag apagado la página no existe', async () => {
    vi.stubEnv('VITE_FEATURE_REPORTS', 'false')
    setup('/reports/income-statement')
    expect(await screen.findByRole('heading', { name: /no encontrada/i })).toBeTruthy()
  })
})

const EMPTY = { income: [], expense: [], totalIncome: '0.00', totalExpense: '0.00', net: '0.00' }
const flow = (over: Partial<CashFlow> = {}): CashFlow => ({
  range: { from: '2026-12-01', to: '2026-12-31' },
  operating: { ...EMPTY, income: [{ category: 'Cobros de clientes', total: '100.00' }], totalIncome: '100.00', net: '100.00' },
  investing: EMPTY, financing: EMPTY, net: '100.00', openingBalance: '10.00', closingBalance: '110.00', ...over,
})
const statement: IncomeStatement = {
  range: { from: '2026-12-01', to: '2026-12-31' }, sales: '100.00', discounts: '0.00', netSales: '100.00', costOfSales: '150.00',
  grossProfit: '-50.00', expenses: [{ category: 'RENT', total: '20.00' }, { category: 'NEW_ONE', total: '5.00' }], totalExpenses: '25.00',
  operatingProfit: '-75.00', otherIncome: [], totalOtherIncome: '0.00', otherExpenses: [{ category: 'Otros egresos', total: '1.50' }],
  totalOtherExpenses: '1.50', profitBeforeTax: '-76.50', uncosted: { sales: '0.00', products: 0 },
}
const linesTotal = (rows: readonly StatementRow[]) =>
  rows.filter((r) => r.kind === 'line' && !r.label.startsWith('Saldo')).reduce((n, r) => n + signedCents(r.amount!), 0n)

describe('filas de los reportes', () => {
  it('las líneas suman el total, también con pérdida y categorías desconocidas', () => {
    const rows = incomeRows(statement)
    expect(linesTotal(rows)).toBe(-7650n)
    expect(rows.find((r) => r.label === 'Descuentos')?.amount).toBe('0.00')
    expect(rows.map((r) => r.label)).toEqual(expect.arrayContaining(['Alquiler', 'NEW_ONE', 'Otros ingresos y egresos']))
    expect(incomeRows({ ...statement, otherExpenses: [] }).some((r) => r.label === 'Otros ingresos y egresos')).toBe(false)
    expect(linesTotal(cashFlowRows(flow()))).toBe(10000n)
  })

  it('el CSV lleva los importes como número y las secciones sin importe', () => {
    expect(statementCsv(incomeRows(statement)).split('\r\n').slice(0, 7)).toEqual([
      `${BOM}"Concepto";"Importe"`, '"Ventas";"100.00"', '"Descuentos";"0.00"', '"Ventas netas";"100.00"',
      '"Costo de ventas";"-150.00"', '"Utilidad bruta";"-50.00"', '"Gastos operativos";""',
    ])
  })

  it('detecta cuándo los saldos no explican la variación', () => {
    expect(balancesMatch(flow())).toBe(true)
    expect(balancesMatch(flow({ closingBalance: '90.00' }))).toBe(false)
    // En descubierto: de -30 a -80 son -50.
    expect(balancesMatch(flow({ net: '-50.00', openingBalance: '-30.00', closingBalance: '-80.00' }))).toBe(true)
    expect(balancesMatch(flow({ openingBalance: null, closingBalance: null }))).toBe(true)
  })
})
