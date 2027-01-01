// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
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
import { createAnalyticsHandlers } from '@/mocks/analytics'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { respondWith } from '@/mocks/mockSupport'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { monthlyBalance, monthsRange } from '@/services/dashboard/months'
import { groupByPeriod, changeOf, granularityOf, niceMax } from '@/services/dashboard/salesByPeriod'
import { dashboardRange, previousRange, rangeError } from '@/services/dashboard/period'

/** Dashboard on the real routes, with the analytics mock. Today: Wednesday 23/12/2026. */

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
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'VIEWER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.get(apiUrl('/companies/1/analytics/summary'), ({ request }) => { urls.push(new URL(request.url)) }),
    http.get(apiUrl('/companies/1/customers/:id'), ({ params }) => (
      String(params.id).endsWith('0') ? ok({ id: params.id, fullName: 'Sarai Rodríguez' }) : respondWith(404, false, 'No encontrado', null)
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

const indicatorValue = (label: string) => screen.getByText(label).nextElementSibling?.textContent

describe('dashboard', () => {
  it('menu first, last 30 days by default, indicators with comparison and chart with legend', async () => {
    const { urls } = setup()
    expect(await screen.findByRole('heading', { name: 'Dashboard', level: 1 })).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Total vendido')).toMatch(/RD\$/))
    const ranges = urls.map((url) => `${url.searchParams.get('from')}..${url.searchParams.get('to')}`)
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

  it('the table has one row per group, not per day, in long ranges', async () => {
    const { user } = setup('/dashboard?from=2026-01-01&to=2026-12-23')
    expect(await screen.findByRole('heading', { name: 'Ventas por mes' })).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Ver tabla' }))
    expect(within(screen.getByRole('table')).getAllByRole('row')).toHaveLength(13)
  })

  it('the ranking shows 5 and expands', async () => {
    const { user } = setup()
    const list = await screen.findByRole('list', { name: 'Productos más vendidos' })
    const visible = within(list).getAllByRole('listitem').length
    expect(visible).toBe(5)
    await user.click(screen.getByRole('button', { name: /Ver top/ }))
    expect(within(list).getAllByRole('listitem').length).toBeGreaterThan(visible)
  })

  it('the ranking adds up the variants of an item when asked', async () => {
    const { user } = setup()
    const names = () => within(screen.getByRole('list', { name: 'Productos más vendidos' })).getAllByRole('listitem').map((item) => item.textContent)
    await user.click(await screen.findByRole('button', { name: /Ver top/ }))
    expect(names().filter((name) => name?.startsWith('Camiseta - '))).toHaveLength(2)

    const group = screen.getByRole('button', { name: 'Agrupar variantes' })
    await user.click(group)
    await waitFor(() => expect(names().filter((name) => name?.startsWith('Camiseta'))).toHaveLength(1))
    expect(names().some((name) => name?.startsWith('Camiseta - '))).toBe(false)
    expect(group.getAttribute('aria-pressed')).toBe('true')
  })

  it('changing the period queries again with the new range', async () => {
    const { urls, user } = setup()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    await user.click(screen.getByRole('button', { name: 'Mes anterior' }))
    await waitFor(() => expect(urls.some((url) => url.searchParams.get('from') === '2026-11-01'
      && url.searchParams.get('to') === '2026-11-30')).toBe(true))
    expect(screen.getByRole('button', { name: 'Mes anterior' }).getAttribute('aria-pressed')).toBe('true')
  })

  it.each([
    ['/dashboard?from=2026-12-10&to=2026-12-01', /anterior o igual/],
    ['/dashboard?from=2024-01-01&to=2026-12-01', /no puede superar 366 días/],
    ['/dashboard?from=&to=2026-12-01', /Indica las fechas/],
  ])('invalid range %s: warns and does not query', async (entry, message) => {
    const { urls } = setup(entry)
    expect((await screen.findByRole('alert')).textContent).toMatch(message)
    expect(urls).toHaveLength(0)
  })

  it('receivables: overdue, coming due and the most overdue invoices first', async () => {
    setup('/dashboard', ['REPORTS_READ', 'RECEIVABLES_READ'])
    const list = await screen.findByRole('list', { name: 'Facturas por cobrar' })
    const rows = within(list).getAllByRole('listitem')
    expect(rows).toHaveLength(5)
    const delays = rows.map((row) => Number(/\.\d{2}(\d+) días? de atraso/.exec(row.textContent ?? '')?.[1] ?? 0))
    expect(delays[0]).toBeGreaterThan(0)
    expect(delays).toEqual([...delays].sort((left, right) => right - left))
    expect(within(rows[0]).getByRole('link').getAttribute('href')).toMatch(/^\/receivables\/.+/)
    expect(indicatorValue('Vencido')).toMatch(/RD\$/)
    expect(indicatorValue('Vence en 7 días')).toMatch(/RD\$/)
    expect(screen.queryByRole('heading', { name: 'Stock bajo' })).toBeNull()
  })

  it('without the minimum stock alert it does not show low stock', async () => {
    const settings = initialCompanySettings(1)
    server.use(http.get(apiUrl('/companies/1/settings'), () => ok({ ...settings, inventory: { ...settings.inventory, lowStockAlert: false } })))
    setup('/dashboard', ['REPORTS_READ', 'PRODUCTS_READ', 'COMPANY_READ'])
    await waitFor(() => expect(screen.queryByRole('heading', { name: 'Stock bajo' })).toBeNull())
    cleanup()
    setup('/dashboard', ['REPORTS_READ', 'PRODUCTS_READ'])
    expect(await screen.findByRole('heading', { name: 'Stock bajo' })).toBeTruthy()
  })

  it('receivables: requests what is due from today to 6 days ahead', async () => {
    const ranges: string[] = []
    setup('/dashboard', ['REPORTS_READ', 'RECEIVABLES_READ'])
    server.use(http.get(apiUrl('/companies/1/receivables'), ({ request }) => {
      const urlSearchParams = new URL(request.url).searchParams
      ranges.push(`${urlSearchParams.get('from')}..${urlSearchParams.get('to')}`)
    }))
    await waitFor(() => expect(ranges).toContain('2026-12-23..2026-12-29'))
  })

  it('low stock: out-of-stock first, active products only', async () => {
    const createProduct = (stockStatus: string, index: number) => ({
      id: `${stockStatus}-${index}`, sku: 's', name: `${stockStatus} ${index}`, type: 'PRODUCT', categoryId: 'c', cost: null, price: '1.00',
      minStock: '5', currentStock: stockStatus === 'OUT_OF_STOCK' ? '0' : '2.5', stockStatus, status: 'ACTIVE',
    })
    const totals: Record<string, number> = { OUT_OF_STOCK: 2, LOW: 4, AT_MINIMUM: 1 }
    setup('/dashboard', ['REPORTS_READ', 'PRODUCTS_READ'])
    server.use(http.get(apiUrl('/companies/1/products'), ({ request }) => {
      const urlSearchParams = new URL(request.url).searchParams
      const status = urlSearchParams.get('stockStatus') ?? ''
      if (urlSearchParams.get('status') !== 'ACTIVE') return respondWith(400, false, 'Falta el estado', null)
      return ok({ items: Array.from({ length: totals[status] }, (_, index) => createProduct(status, index)), page: 0, size: 5, totalElements: totals[status], totalPages: 1 })
    }))
    const list = await screen.findByRole('list', { name: 'Productos con stock bajo' })
    expect(within(list).getAllByRole('link').map((element) => element.textContent)).toEqual(['OUT_OF_STOCK 0', 'OUT_OF_STOCK 1', 'LOW 0', 'LOW 1', 'LOW 2'])
    expect(within(list).getAllByText('Quedan 2.5 · mínimo 5')).toHaveLength(3)
    expect(screen.getByText('7 productos por reponer · 2 sin existencias')).toBeTruthy()
    expect(screen.queryByRole('heading', { name: 'Cuentas por cobrar' })).toBeNull()
  })

  describe('expiring lots', () => {
    const CARD = 'Lotes por vencer'
    const permissions = ['REPORTS_READ', 'PRODUCTS_READ', 'INVENTORY_READ', 'COMPANY_READ']
    const createLot = (name: string, expiresOn: string) => ({
      productId: 'p1', productName: 'Yogur', sku: 's', unit: 'UNIT', warehouseId: 'w1', lot: name, expiresOn,
      onHand: '12', reserved: '0', available: '12', expired: expiresOn < '2026-12-23',
    })
    /** Answers the lots and keeps which date each request asked for. */
    function lotsAnswer(items: unknown[], total = items.length) {
      const asked: (string | null)[] = []
      server.use(http.get(apiUrl('/companies/1/inventory/lots'), ({ request }) => {
        asked.push(new URL(request.url).searchParams.get('expiresUntil'))
        return ok({ items, page: 0, size: 5, totalElements: total, totalPages: 1 })
      }))
      return asked
    }
    const withAlertDays = (expiryAlertDays: number[]) => {
      const settings = initialCompanySettings(1)
      server.use(http.get(apiUrl('/companies/1/settings'), () => ok({ ...settings, inventory: { ...settings.inventory, expiryAlertDays } })))
    }

    it('warns 30, 15 and 7 days before, and of the expired ones', async () => {
      setup('/dashboard', permissions)
      const asked = lotsAnswer([
        createLot('A', '2026-12-20'), createLot('B', '2026-12-30'), createLot('C', '2027-01-07'), createLot('D', '2027-01-22'),
      ], 9)
      const rows = within(await screen.findByRole('list', { name: CARD })).getAllByRole('listitem')
      expect(rows.map((row) => row.textContent)).toEqual([
        'YogurA · 12 en existenciaVencido', 'YogurB · 12 en existenciaVence en 7 días',
        'YogurC · 12 en existenciaVence en 15 días', 'YogurD · 12 en existenciaVence en 30 días',
      ])
      const tones = rows.map((row) => row.lastElementChild!.className)
      expect(tones[0]).toBe(tones[1])
      expect(new Set(tones).size).toBe(3)
      expect(screen.getByText('9 lotes vencidos o que vencen en 30 días o menos')).toBeTruthy()
      expect(screen.getByRole('link', { name: 'Ver lotes' }).getAttribute('href')).toBe('/inventory/lots')
      expect(asked).toEqual(['2027-01-22'])
    })

    it('uses the days of the company', async () => {
      setup('/dashboard', permissions)
      withAlertDays([60])
      const asked = lotsAnswer([createLot('A', '2027-02-10')])
      expect(await screen.findByText('Vence en 49 días')).toBeTruthy()
      expect(await screen.findByText('1 lote vencido o que vence en 60 días o menos')).toBeTruthy()
      expect(asked.at(-1)).toBe('2027-02-21')
    })

    it('there is no card with nothing to warn about, without days or without the permission', async () => {
      setup('/dashboard', permissions)
      const none = lotsAnswer([])
      await waitFor(() => expect(none).toHaveLength(1))
      expect(await screen.findByRole('heading', { name: 'Stock bajo' })).toBeTruthy()
      expect(screen.queryByText(CARD)).toBeNull()
      cleanup()

      setup('/dashboard', permissions)
      withAlertDays([])
      lotsAnswer([createLot('A', '2026-12-20')])
      expect(await screen.findByRole('heading', { name: 'Stock bajo' })).toBeTruthy()
      await waitFor(() => expect(screen.queryByText(CARD)).toBeNull())
      cleanup()

      setup('/dashboard', permissions.filter((permission) => permission !== 'INVENTORY_READ'))
      const denied = lotsAnswer([createLot('A', '2026-12-20')])
      expect(await screen.findByRole('heading', { name: 'Stock bajo' })).toBeTruthy()
      expect(denied).toHaveLength(0)
    })

    it('says so if it fails', async () => {
      setup('/dashboard', permissions)
      server.use(http.get(apiUrl('/companies/1/inventory/lots'), () => respondWith(503, false, 'Servicio no disponible', null)))
      expect(await screen.findByText(/No se pudieron cargar los lotes por vencer/)).toBeTruthy()
    })
  })

  it('sales and expenses by month: chart with legend and table with the breakdown', async () => {
    const { user } = setup()
    expect(await screen.findByRole('img', { name: 'Ventas contra compras y gastos, por mes' })).toBeTruthy()
    expect(within(screen.getByRole('list', { name: 'Leyenda de ventas y gastos' })).getAllByRole('listitem').map((li) => li.textContent))
      .toEqual(['Ventas', 'Compras y gastos'])
    await user.click(screen.getByRole('button', { name: 'Ver tabla por mes' }))
    const rows = within(screen.getByRole('table', { name: 'Ventas y gastos por mes' })).getAllByRole('row')
    expect(rows).toHaveLength(7)
    expect(rows[6].textContent).toMatch(/^dic 26.*12,500\.00/)
  })

  it("if today's cards fail, each one says so inside and the rest stays visible", async () => {
    setup('/dashboard', ['REPORTS_READ', 'RECEIVABLES_READ', 'PRODUCTS_READ'])
    const unavailableResponse = () => respondWith(503, false, 'Servicio no disponible', null)
    server.use(
      http.get(apiUrl('/companies/1/receivables'), unavailableResponse), http.get(apiUrl('/companies/1/products'), unavailableResponse),
      http.get(apiUrl('/companies/1/analytics/purchases/daily'), unavailableResponse),
    )
    expect(await screen.findByText(/No se pudieron cargar las cuentas por cobrar/)).toBeTruthy()
    expect(await screen.findByText(/No se pudo cargar el stock bajo/)).toBeTruthy()
    expect(await screen.findByText(/No se pudieron cargar las ventas y gastos por mes/)).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Total vendido')).toMatch(/RD\$/))
    expect(screen.queryByText('No se pudo cargar el dashboard')).toBeNull()
  })

  it('alerts: drop in sales and customers who stopped buying, with name and link if possible', async () => {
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

  it('alerts: shows 3 customers, expands and says how many are left out', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/1/analytics/alerts'), () => ok({
      asOf: '2026-12-23', salesEvaluated: true, salesDrop: null, inactiveCustomerCount: 12,
      inactiveCustomers: Array.from({ length: 10 }, (_, index) => ({
        customerId: `c${index}`, lastPurchase: '2026-11-01', daysSince: 52, usualIntervalDays: 1, total: '100.00',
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
  ])('no alerts (sales evaluated: %s)', async (salesEvaluated, message, notes) => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/alerts'), () => ok({
      asOf: '2026-12-23', salesEvaluated, salesDrop: null, inactiveCustomerCount: 0, inactiveCustomers: [],
    })))
    expect(await screen.findByText(message)).toBeTruthy()
    expect(screen.queryByText(/historial suficiente para detectar/) !== null).toBe(notes)
  })

  it('if the alerts fail, the rest of the dashboard stays visible', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/alerts'), () => respondWith(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText(/No se pudieron cargar las alertas/)).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Total vendido')).toMatch(/RD\$/))
    expect(screen.queryByText('No se pudo cargar el dashboard')).toBeNull()
  })

  it('month projection: estimated close, sold to date and comparison with the previous month', async () => {
    setup()
    expect(await screen.findByRole('heading', { name: 'Proyección de ventas del mes' })).toBeTruthy()
    expect(await screen.findByText('Cierre estimado')).toBeTruthy()
    expect(screen.getByText('Vendido al 23/12/2026')).toBeTruthy()
    expect(screen.getByText(/vs\. mes anterior/)).toBeTruthy()
    expect(screen.getByText(/diciembre de 2026/)).toBeTruthy()
  })

  it('projection without enough history: explains it and shows what was sold', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/sales/projection'), () => ok({
      month: { from: '2026-12-01', to: '2026-12-31' }, asOf: '2026-12-23', actual: '1500.00', projected: null,
      previousMonth: '0.00', historyDays: 5,
    })))
    expect((await screen.findByText(/historial suficiente/)).textContent).toMatch(/1,500\.00/)
    expect(screen.queryByText('Cierre estimado')).toBeNull()
  })

  it('if the projection fails, the rest of the dashboard stays visible', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/sales/projection'), () => respondWith(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText(/No se pudo cargar la proyección/)).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Total vendido')).toMatch(/RD\$/))
    expect(screen.queryByText('No se pudo cargar el dashboard')).toBeNull()
  })

  it('with the Básico plan it offers the projection and the alerts without requesting them from the server', async () => {
    let asked = 0
    server.events.on('request:start', ({ request }) => { if (/alerts|projection/.test(request.url)) asked++ })
    setup('/dashboard', ['REPORTS_READ', 'SUBSCRIPTION_READ'])
    expect(await screen.findByText('Incluido en el plan Pro')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver planes' }).getAttribute('href')).toBe('/team/subscription')
    await waitFor(() => expect(indicatorValue('Total vendido')).toMatch(/RD\$/))
    server.events.removeAllListeners()
    expect(asked).toBe(0)
  })

  it('shows the server error with retry', async () => {
    setup()
    server.use(http.get(apiUrl('/companies/1/analytics/summary'), () => respondWith(503, false, 'Servicio no disponible', null)))
    expect(await screen.findByText('No se pudo cargar el dashboard')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Reintentar' })).toBeTruthy()
  })

  it('without REPORTS_READ: no access and not in the menu', async () => {
    setup('/dashboard', ['SALES_READ'])
    expect(await screen.findByRole('heading', { name: /sin acceso/i })).toBeTruthy()
    expect(within(screen.getByRole('navigation', { name: 'Módulos' })).queryByRole('link', { name: /Dashboard/ })).toBeNull()
  })

  it('with the flag off it answers "Página no encontrada"', async () => {
    vi.stubEnv('VITE_FEATURE_DASHBOARD', 'false')
    setup()
    expect(await screen.findByRole('heading', { name: /no encontrada/i })).toBeTruthy()
  })
})

describe('model', () => {
  it('groups by day, week or month depending on the length of the range', () => {
    expect(granularityOf('2026-12-01', '2026-12-31')).toBe('day')
    expect(granularityOf('2026-09-01', '2026-12-31')).toBe('week')
    expect(granularityOf('2026-01-01', '2026-12-31')).toBe('month')
  })
  it('bucketize fills gaps with zero and trims the first week to the range', () => {
    const sale = { day: '2026-12-02', count: 2, total: '5.50', cash: '5.00', credit: '0.50' }
    expect(groupByPeriod('2026-12-01', '2026-12-03', [sale]).map((bucket) => bucket.total)).toEqual(['0.00', '5.50', '0.00'])
    const weeks = groupByPeriod('2026-12-02', '2026-12-14', [sale], 'week')
    expect(weeks.map((week) => [week.from, week.to])).toEqual([['2026-12-02', '2026-12-06'], ['2026-12-07', '2026-12-13'], ['2026-12-14', '2026-12-14']])
    expect(weeks[0]).toMatchObject({ count: 2, cash: '5.00', credit: '0.50' })
  })
  it('ranges: previous period and validation', () => {
    expect(dashboardRange('last7', NOW)).toEqual({ from: '2026-12-17', to: '2026-12-23' })
    expect(previousRange({ from: '2026-12-01', to: '2026-12-10' })).toEqual({ from: '2026-11-21', to: '2026-11-30' })
    expect(rangeError('2026-01-01', '2026-12-31')).toBeNull()
    expect(rangeError('2025-01-01', '2026-01-02')).toMatch(/366/)
  })
  it('balance by month: adds goods and expenses, without assets or empty leading months', () => {
    expect(monthsRange(NOW)).toEqual({ from: '2026-07-01', to: '2026-12-23' })
    expect(monthsRange(new Date('2027-02-10T15:00:00Z')).from).toBe('2026-09-01')
    const createSale = (day: string, total: string) => ({ day, count: 1, total, cash: total, credit: '0.00' })
    const createPurchase = (day: string, type: 'PURCHASE' | 'EXPENSE' | 'ASSET', total: string) => ({ day, type, count: 1, total })
    const months = monthlyBalance(monthsRange(NOW), [createSale('2026-10-31', '100.00'), createSale('2026-12-01', '50.10')],
      [createPurchase('2026-10-01', 'PURCHASE', '60.00'), createPurchase('2026-10-02', 'EXPENSE', '70.50'), createPurchase('2026-09-03', 'ASSET', '999.00')])
    expect(months.map((month) => [month.key, month.sales, month.costs, month.difference])).toEqual([
      ['2026-10-01', '100.00', '130.50', '-30.50'], ['2026-11-01', '0.00', '0.00', '0.00'], ['2026-12-01', '50.10', '0.00', '50.10'],
    ])
    expect(monthlyBalance(monthsRange(NOW), [], [])).toEqual([])
  })
  it('changeOf and niceMax', () => {
    expect(changeOf('150.00', '100.00')).toBeCloseTo(0.5)
    expect(changeOf('10.00', '0.00')).toBeNull()
    expect([0, 7, 13, 3_400, 51_000].map(niceMax)).toEqual([1, 10, 20, 5_000, 100_000])
  })
})
