// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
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
import { createAnalyticsHandlers } from '@/mocks/analytics'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { respond } from '@/mocks/support'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { monthlyBalance, monthsRange } from './model/months'
import { bucketize, changeOf, granularityOf, niceMax } from './model/days'
import { dashboardRange, previousRange, rangeError } from './model/period'

/** Dashboard sobre las rutas reales, con el mock de analítica. Hoy: miércoles 23/12/2026. */

const NOW = new Date('2026-12-23T15:00:00Z')

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  vi.stubEnv('VITE_FEATURE_DASHBOARD', 'true')
  vi.stubEnv('VITE_MOCK_DASHBOARD', 'false')
  vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
  resetProductsMock()
  resetReceivablesMock()
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(entry = '/dashboard', permissions: string[] = ['REPORTS_READ', 'INSIGHTS_READ', 'CUSTOMERS_READ']) {
  const urls: URL[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'VIEWER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    http.get(apiUrl('/companies/1/analytics/summary'), ({ request }) => { urls.push(new URL(request.url)) }),
    http.get(apiUrl('/companies/1/customers/:id'), ({ params }) => (
      String(params.id).endsWith('0') ? ok({ id: params.id, fullName: 'Sarai Rodríguez' }) : respond(404, false, 'No encontrado', null)
    )),
    ...createAnalyticsHandlers({ latencyMs: 0, now: () => NOW }),
    ...createReceivablesHandlers({ latencyMs: 0, now: () => NOW }),
    ...createProductsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { urls, user: userEvent.setup() }
}

const indicator = (label: string) => screen.getByText(label).nextElementSibling?.textContent

describe('dashboard', () => {
  it('menú primero, últimos 30 días por defecto, indicadores con comparación y gráfico con leyenda', async () => {
    const { urls } = setup()
    expect(await screen.findByRole('heading', { name: 'Dashboard', level: 1 })).toBeTruthy()
    await waitFor(() => expect(indicator('Total vendido')).toMatch(/RD\$/))
    const ranges = urls.map((u) => `${u.searchParams.get('from')}..${u.searchParams.get('to')}`)
    expect(ranges).toContain('2026-11-24..2026-12-23')
    expect(ranges).toContain('2026-10-25..2026-11-23')
    expect(screen.getByRole('button', { name: '30 días' }).getAttribute('aria-pressed')).toBe('true')
    expect(within(screen.getByRole('navigation', { name: 'Módulos' })).getAllByRole('link')[0].textContent).toContain('Dashboard')
    expect(await screen.findByRole('img', { name: /Ventas por período/ })).toBeTruthy()
    expect(within(screen.getByRole('list', { name: 'Leyenda' })).getAllByRole('listitem').map((li) => li.textContent))
      .toEqual(['Contado', 'Crédito'])
    expect(screen.getAllByText(/vs\. período anterior/).length).toBeGreaterThan(0)
    expect(within(screen.getByRole('list', { name: 'Compras por tipo' })).getAllByRole('listitem')).toHaveLength(3)
  })

  it('la tabla tiene una fila por grupo, no por día, en rangos largos', async () => {
    const { user } = setup('/dashboard?from=2026-01-01&to=2026-12-23')
    expect(await screen.findByRole('heading', { name: 'Ventas por mes' })).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Ver tabla' }))
    expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(13)
  })

  it('el ranking muestra 5 y se expande', async () => {
    const { user } = setup()
    const list = await screen.findByRole('list', { name: 'Productos más vendidos' })
    const visible = within(list).getAllByRole('listitem').length
    expect(visible).toBe(5)
    await user.click(screen.getByRole('button', { name: /Ver top/ }))
    expect(within(list).getAllByRole('listitem').length).toBeGreaterThan(visible)
  })

  it('cambiar el período vuelve a consultar con el nuevo rango', async () => {
    const { urls, user } = setup()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    await user.click(screen.getByRole('button', { name: 'Mes anterior' }))
    await waitFor(() => expect(urls.some((u) => u.searchParams.get('from') === '2026-11-01'
      && u.searchParams.get('to') === '2026-11-30')).toBe(true))
    expect(screen.getByRole('button', { name: 'Mes anterior' }).getAttribute('aria-pressed')).toBe('true')
  })

  it.each([
    ['/dashboard?from=2026-12-10&to=2026-12-01', /anterior o igual/],
    ['/dashboard?from=2024-01-01&to=2026-12-01', /no puede superar 366 días/],
    ['/dashboard?from=&to=2026-12-01', /Indica las fechas/],
  ])('rango inválido %s: avisa y no consulta', async (entry, message) => {
    const { urls } = setup(entry)
    expect((await screen.findByRole('alert')).textContent).toMatch(message)
    expect(urls).toHaveLength(0)
  })

  it('cuentas por cobrar: vencido, por vencer y las facturas más atrasadas primero', async () => {
    setup('/dashboard', ['REPORTS_READ', 'RECEIVABLES_READ'])
    const list = await screen.findByRole('list', { name: 'Facturas por cobrar' })
    const rows = within(list).getAllByRole('listitem')
    expect(rows).toHaveLength(5)
    const delays = rows.map((r) => Number(/\.\d{2}(\d+) días? de atraso/.exec(r.textContent ?? '')?.[1] ?? 0))
    expect(delays[0]).toBeGreaterThan(0)
    expect(delays).toEqual([...delays].sort((a, b) => b - a))
    expect(within(rows[0]).getByRole('link').getAttribute('href')).toMatch(/^\/receivables\/.+/)
    expect(indicator('Vencido')).toMatch(/RD\$/)
    expect(indicator('Vence en 7 días')).toMatch(/RD\$/)
    expect(screen.queryByRole('heading', { name: 'Stock bajo' })).toBeNull()
  })

  it('sin el aviso de existencia mínima no muestra el stock bajo', async () => {
    const settings = initialCompanySettings(1)
    server.use(http.get(apiUrl('/companies/1/settings'), () => ok({ ...settings, inventory: { lowStockAlert: false } })))
    setup('/dashboard', ['REPORTS_READ', 'PRODUCTS_READ', 'COMPANY_SETTINGS_READ'])
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Stock bajo' })).toBeNull())
    cleanup()
    setup('/dashboard', ['REPORTS_READ', 'PRODUCTS_READ'])
    expect(await screen.findByRole('heading', { name: 'Stock bajo' })).toBeTruthy()
  })

  it('cuentas por cobrar: pide lo que vence de hoy a 6 días', async () => {
    const ranges: string[] = []
    setup('/dashboard', ['REPORTS_READ', 'RECEIVABLES_READ'])
    server.use(http.get(apiUrl('/companies/1/receivables'), ({ request }) => {
      const p = new URL(request.url).searchParams
      ranges.push(`${p.get('from')}..${p.get('to')}`)
    }))
    await waitFor(() => expect(ranges).toContain('2026-12-23..2026-12-29'))
  })

  it('stock bajo: primero lo agotado, solo productos activos', async () => {
    const product = (stockStatus: string, i: number) => ({
      id: `${stockStatus}-${i}`, sku: 's', name: `${stockStatus} ${i}`, type: 'PRODUCT', category: 'OTHER', cost: null, price: '1.00',
      minStock: '5', currentStock: stockStatus === 'OUT_OF_STOCK' ? '0' : '2.5', stockStatus, status: 'ACTIVE',
    })
    const totals: Record<string, number> = { OUT_OF_STOCK: 2, LOW: 4, AT_MINIMUM: 1 }
    setup('/dashboard', ['REPORTS_READ', 'PRODUCTS_READ'])
    server.use(http.get(apiUrl('/companies/1/products'), ({ request }) => {
      const p = new URL(request.url).searchParams
      const status = p.get('stockStatus') ?? ''
      if (p.get('status') !== 'ACTIVE') return respond(400, false, 'Falta el estado', null)
      return ok({ items: Array.from({ length: totals[status] }, (_, i) => product(status, i)), page: 0, size: 5, totalElements: totals[status], totalPages: 1 })
    }))
    const list = await screen.findByRole('list', { name: 'Productos con stock bajo' })
    expect(within(list).getAllByRole('link').map((a) => a.textContent)).toEqual(['OUT_OF_STOCK 0', 'OUT_OF_STOCK 1', 'LOW 0', 'LOW 1', 'LOW 2'])
    expect(within(list).getAllByText('Quedan 2.5 · mínimo 5')).toHaveLength(3)
    expect(screen.getByText('7 productos por reponer · 2 sin existencias')).toBeTruthy()
    expect(screen.queryByRole('heading', { name: 'Cuentas por cobrar' })).toBeNull()
  })

  it('ventas y gastos por mes: gráfico con leyenda y tabla con el desglose', async () => {
    const { user } = setup()
    expect(await screen.findByRole('img', { name: 'Ventas contra compras y gastos, por mes' })).toBeTruthy()
    expect(within(screen.getByRole('list', { name: 'Leyenda de ventas y gastos' })).getAllByRole('listitem').map((li) => li.textContent))
      .toEqual(['Ventas', 'Compras y gastos'])
    await user.click(screen.getByRole('button', { name: 'Ver tabla por mes' }))
    const rows = within(screen.getByRole('table', { name: 'Ventas y gastos por mes' })).getAllByRole('row')
    expect(rows).toHaveLength(7)
    expect(rows[6].textContent).toMatch(/^dic 26.*12,500\.00/)
  })

  it('si fallan las tarjetas de hoy, avisan dentro de cada una y el resto sigue visible', async () => {
    setup('/dashboard', ['REPORTS_READ', 'RECEIVABLES_READ', 'PRODUCTS_READ'])
    const down = () => respond(503, false, 'Servicio no disponible', null)
    server.use(
      http.get(apiUrl('/companies/1/receivables'), down), http.get(apiUrl('/companies/1/products'), down),
      http.get(apiUrl('/companies/1/analytics/purchases/daily'), down),
    )
    expect(await screen.findByText(/No se pudieron cargar las cuentas por cobrar/)).toBeTruthy()
    expect(await screen.findByText(/No se pudo cargar el stock bajo/)).toBeTruthy()
    expect(await screen.findByText(/No se pudieron cargar las ventas y gastos por mes/)).toBeTruthy()
    await waitFor(() => expect(indicator('Total vendido')).toMatch(/RD\$/))
    expect(screen.queryByText('No se pudo cargar el dashboard')).toBeNull()
  })

  it('alertas: caída de ventas y clientes que dejaron de comprar, con nombre y enlace si se puede', async () => {
    vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
    setup()
    const list = await screen.findByRole('list', { name: 'Alertas' })
    const link = await within(list).findByRole('link', { name: 'Sarai Rodríguez' })
    expect(link.getAttribute('href')).toMatch(/^\/customers\/.*0$/)
    expect(await within(list).findByText('Cliente sin nombre disponible')).toBeTruthy()
    const items = within(list).getAllByRole('listitem').map((li) => li.textContent)
    expect(items).toHaveLength(3)
    expect(items[0]).toMatch(/35\s?% menos de lo habitual.*09\/12\/2026 al 22\/12\/2026/)
    expect(items[1]).toMatch(/45 días sin comprar.*cada 12 días/)
  })

  it('alertas: muestra 3 clientes, se expande y dice cuántos quedan fuera', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/1/analytics/alerts'), () => ok({
      asOf: '2026-12-23', salesEvaluated: true, salesDrop: null, inactiveCustomerCount: 12,
      inactiveCustomers: Array.from({ length: 10 }, (_, i) => ({
        customerId: `c${i}`, lastPurchase: '2026-11-01', daysSince: 52, usualIntervalDays: 1, total: '100.00',
      })),
    })))
    const list = await screen.findByRole('list', { name: 'Alertas' })
    expect(within(list).getAllByRole('listitem')).toHaveLength(3)
    await user.click(screen.getByRole('button', { name: 'Ver 10 clientes' }))
    expect(within(list).getAllByRole('listitem')).toHaveLength(10)
    expect(screen.getByText(/Y 2 más/)).toBeTruthy()
  })

  it.each([
    [true, /Sin alertas/, false],
    [false, /Ningún cliente habitual/, true],
  ])('sin alertas (ventas evaluadas: %s)', async (salesEvaluated, message, notes) => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/alerts'), () => ok({
      asOf: '2026-12-23', salesEvaluated, salesDrop: null, inactiveCustomerCount: 0, inactiveCustomers: [],
    })))
    expect(await screen.findByText(message)).toBeTruthy()
    expect(screen.queryByText(/historial suficiente para detectar/) !== null).toBe(notes)
  })

  it('si fallan las alertas, el resto del dashboard sigue visible', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/alerts'), () => respond(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText(/No se pudieron cargar las alertas/)).toBeTruthy()
    await waitFor(() => expect(indicator('Total vendido')).toMatch(/RD\$/))
    expect(screen.queryByText('No se pudo cargar el dashboard')).toBeNull()
  })

  it('proyección del mes: cierre estimado, vendido a hoy y comparación con el mes anterior', async () => {
    setup()
    expect(await screen.findByRole('heading', { name: 'Proyección de ventas del mes' })).toBeTruthy()
    expect(await screen.findByText('Cierre estimado')).toBeTruthy()
    expect(screen.getByText('Vendido al 23/12/2026')).toBeTruthy()
    expect(screen.getByText(/vs\. mes anterior/)).toBeTruthy()
    expect(screen.getByText(/diciembre de 2026/)).toBeTruthy()
  })

  it('proyección sin historial suficiente: lo explica y muestra lo vendido', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/sales/projection'), () => ok({
      month: { from: '2026-12-01', to: '2026-12-31' }, asOf: '2026-12-23', actual: '1500.00', projected: null,
      previousMonth: '0.00', historyDays: 5,
    })))
    expect((await screen.findByText(/historial suficiente/)).textContent).toMatch(/1,500\.00/)
    expect(screen.queryByText('Cierre estimado')).toBeNull()
  })

  it('si falla la proyección, el resto del dashboard sigue visible', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/sales/projection'), () => respond(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText(/No se pudo cargar la proyección/)).toBeTruthy()
    await waitFor(() => expect(indicator('Total vendido')).toMatch(/RD\$/))
    expect(screen.queryByText('No se pudo cargar el dashboard')).toBeNull()
  })

  it('con el plan Básico ofrece la proyección y las alertas sin pedirlas al servidor', async () => {
    let asked = 0
    server.events.on('request:start', ({ request }) => { if (/alerts|projection/.test(request.url)) asked++ })
    setup('/dashboard', ['REPORTS_READ', 'SUBSCRIPTION_READ'])
    expect(await screen.findByText('Incluido en el plan Pro')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver planes' }).getAttribute('href')).toBe('/team/subscription')
    await waitFor(() => expect(indicator('Total vendido')).toMatch(/RD\$/))
    server.events.removeAllListeners()
    expect(asked).toBe(0)
  })

  it('muestra el error del servidor con reintentar', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/summary'), () => respond(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText('No se pudo cargar el dashboard')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Reintentar' })).toBeTruthy()
  })

  it('sin REPORTS_READ: sin acceso y fuera del menú', async () => {
    setup('/dashboard', ['SALES_READ'])
    expect(await screen.findByRole('heading', { name: /sin acceso/i })).toBeTruthy()
    expect(within(screen.getByRole('navigation', { name: 'Módulos' })).queryByRole('link', { name: /Dashboard/ })).toBeNull()
  })

  it('con el flag apagado responde "Página no encontrada"', async () => {
    vi.stubEnv('VITE_FEATURE_DASHBOARD', 'false')
    setup()
    expect(await screen.findByRole('heading', { name: /no encontrada/i })).toBeTruthy()
  })
})

describe('modelo', () => {
  it('agrupa por día, semana o mes según el largo del rango', () => {
    expect(granularityOf('2026-12-01', '2026-12-31')).toBe('day')
    expect(granularityOf('2026-09-01', '2026-12-31')).toBe('week')
    expect(granularityOf('2026-01-01', '2026-12-31')).toBe('month')
  })
  it('bucketize completa huecos con cero y recorta la primera semana al rango', () => {
    const sale = { day: '2026-12-02', count: 2, total: '5.50', cash: '5.00', credit: '0.50' }
    expect(bucketize('2026-12-01', '2026-12-03', [sale]).map((b) => b.total)).toEqual(['0.00', '5.50', '0.00'])
    const weeks = bucketize('2026-12-02', '2026-12-14', [sale], 'week')
    expect(weeks.map((b) => [b.from, b.to])).toEqual([['2026-12-02', '2026-12-06'], ['2026-12-07', '2026-12-13'], ['2026-12-14', '2026-12-14']])
    expect(weeks[0]).toMatchObject({ count: 2, cash: '5.00', credit: '0.50' })
  })
  it('rangos: período anterior y validación', () => {
    expect(dashboardRange('last7', NOW)).toEqual({ from: '2026-12-17', to: '2026-12-23' })
    expect(previousRange({ from: '2026-12-01', to: '2026-12-10' })).toEqual({ from: '2026-11-21', to: '2026-11-30' })
    expect(rangeError('2026-01-01', '2026-12-31')).toBeNull()
    expect(rangeError('2025-01-01', '2026-01-02')).toMatch(/366/)
  })
  it('balance por mes: suma mercancía y gastos, sin activos ni meses iniciales vacíos', () => {
    expect(monthsRange(NOW)).toEqual({ from: '2026-07-01', to: '2026-12-23' })
    expect(monthsRange(new Date('2027-02-10T15:00:00Z')).from).toBe('2026-09-01')
    const sale = (day: string, total: string) => ({ day, count: 1, total, cash: total, credit: '0.00' })
    const buy = (day: string, type: 'PURCHASE' | 'EXPENSE' | 'ASSET', total: string) => ({ day, type, count: 1, total })
    const months = monthlyBalance(monthsRange(NOW), [sale('2026-10-31', '100.00'), sale('2026-12-01', '50.10')],
      [buy('2026-10-01', 'PURCHASE', '60.00'), buy('2026-10-02', 'EXPENSE', '70.50'), buy('2026-09-03', 'ASSET', '999.00')])
    expect(months.map((m) => [m.key, m.sales, m.costs, m.difference])).toEqual([
      ['2026-10-01', '100.00', '130.50', '-30.50'], ['2026-11-01', '0.00', '0.00', '0.00'], ['2026-12-01', '50.10', '0.00', '50.10'],
    ])
    expect(monthlyBalance(monthsRange(NOW), [], [])).toEqual([])
  })
  it('changeOf y niceMax', () => {
    expect(changeOf('150.00', '100.00')).toBeCloseTo(0.5)
    expect(changeOf('10.00', '0.00')).toBeNull()
    expect([0, 7, 13, 3_400, 51_000].map(niceMax)).toEqual([1, 10, 20, 5_000, 100_000])
  })
})
