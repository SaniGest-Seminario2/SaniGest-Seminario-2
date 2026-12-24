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
import { createAnalyticsHandlers } from '@/mocks/analytics'
import { respond } from '@/mocks/support'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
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
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(entry = '/dashboard', permissions: string[] = ['REPORTS_READ', 'CUSTOMERS_READ']) {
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
    expect(within(screen.getByRole('navigation')).getAllByRole('link')[0].textContent).toContain('Dashboard')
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

  it('muestra el error del servidor con reintentar', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/summary'), () => respond(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText('No se pudo cargar el dashboard')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Reintentar' })).toBeTruthy()
  })

  it('sin REPORTS_READ: sin acceso y fuera del menú', async () => {
    setup('/dashboard', ['SALES_READ'])
    expect(await screen.findByRole('heading', { name: /sin acceso/i })).toBeTruthy()
    expect(within(screen.getByRole('navigation')).queryByRole('link', { name: /Dashboard/ })).toBeNull()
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
  it('changeOf y niceMax', () => {
    expect(changeOf('150.00', '100.00')).toBeCloseTo(0.5)
    expect(changeOf('10.00', '0.00')).toBeNull()
    expect([0, 7, 13, 3_400, 51_000].map(niceMax)).toEqual([1, 10, 20, 5_000, 100_000])
  })
})
