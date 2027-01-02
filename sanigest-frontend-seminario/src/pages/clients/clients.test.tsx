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
import { createIt1Handlers } from '@/mocks/it1'
import { createMonthClosingHandlers } from '@/mocks/monthClosing'
import { createReport606Handlers } from '@/mocks/report606'
import { createSalesTaxReportHandlers } from '@/mocks/salesTaxReports'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import type { MyCompanyBody, Role } from '@/types/membership'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'

vi.mock('@/services/auth/keycloak', () => ({
  initAuth: vi.fn(async (store: { dispatch: (action: unknown) => unknown }) => {
    store.dispatch(tokenReceived('token'))
    return true
  }),
  login: vi.fn(), logout: vi.fn(), signIn: vi.fn(),
}))

/** "Mis clientes" on the real routes and startup, with the report mocks. Today: 16/12/2026, with the 606 overdue and the IT-1 not. */

const REPORTS = ['REPORTS_READ', 'DGII_MODULES', 'FINANCE_READ', 'PURCHASES_READ', 'EXPENSES_READ', 'INVOICES_READ', 'PAYMENTS_READ', 'REPORTS_EXPORT', 'MONTHS_CLOSE']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  localStorage.clear()
  sessionStorage.clear()
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-12-16T15:00:00Z'))
  vi.stubEnv('VITE_FEATURE_REPORTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

const createClient = (companyId: number, role: Role = 'ACCOUNTANT', change: Partial<MyCompanyBody> = {}): MyCompanyBody =>
  ({ companyId, companyName: `Cliente ${companyId}`, membershipId: `m-${companyId}`, role, membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z', language: 'es-DO', country: 'DO', ...change })

function setup(companies: MyCompanyBody[], path = '/') {
  const me = { id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' }
  server.use(
    http.post(apiUrl('/users/me/bootstrap'), () => ok(me)),
    http.get(apiUrl('/users/me'), () => ok(me)),
    http.get(apiUrl('/users/me/companies'), () => ok(companies)),
    http.get(apiUrl('/users/me/invitations'), () => ok([])),
    permissionsHandler(Object.fromEntries(companies.map((company) => [company.companyId, REPORTS]))),
    ...createReport606Handlers({ latencyMs: 0 }), ...createSalesTaxReportHandlers({ latencyMs: 0 }), ...createIt1Handlers({ latencyMs: 0 }),
    ...createMonthClosingHandlers({ latencyMs: 0 }), ...createTaxFilingHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { user: userEvent.setup(), router, store }
}

const rowOf = async (name: string) => within((await screen.findByText(name)).closest('tr') as HTMLElement)

describe('My clients', () => {
  it('is the first thing seen by someone who only manages clients: what is missing and overdue in each one', async () => {
    const { router, store } = setup([createClient(1), createClient(2), createClient(3, 'ACCOUNTANT', { membershipStatus: 'SUSPENDED' })])
    expect(await screen.findByRole('heading', { name: 'Mis clientes' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/clients')
    expect(store.getState().activeCompany.companyId).toBeNull()
    expect(screen.getByText(/noviembre de 2026.*vencen el 15\/12\/2026.*20\/12\/2026/)).toBeTruthy()

    const row = await rowOf('Cliente 1')
    expect(await row.findAllByText('Vencido')).toHaveLength(3)
    expect(row.getByText('Pendiente')).toBeTruthy()
    expect(await row.findByText('Abierto')).toBeTruthy()
    expect((await row.findAllByText(/con problemas/)).length).toBeGreaterThan(0)
    expect(await row.findByText(/A pagar RD\$|Saldo a favor RD\$/)).toBeTruthy()
    expect(screen.queryByText('Cliente 3')).toBeNull()
  })

  it('a client from another country only has the month closing', async () => {
    setup([createClient(1), createClient(2, 'ACCOUNTANT', { country: 'US' })])
    const row = await rowOf('Cliente 2')
    expect(await row.findByText('Abierto')).toBeTruthy()
    expect(row.getAllByText('No aplica en su país')).toHaveLength(4)
    expect(row.queryByRole('button', { name: /606/ })).toBeNull()
  })

  it('marks a form as filed without entering the company', async () => {
    const { user } = setup([createClient(1), createClient(2)])
    const row = await rowOf('Cliente 2')
    await user.click(await row.findByRole('button', { name: 'Marcar como presentado el 606 de Cliente 2' }))
    const dialog = within(screen.getByRole('dialog'))
    expect(dialog.getByText('Cliente 2')).toBeTruthy()
    const date = dialog.getByLabelText(/Fecha en que se presentó/)
    await user.clear(date)
    await user.type(date, '2026-11-30')
    await user.click(dialog.getByRole('button', { name: 'Guardar' }))
    expect(await dialog.findByText('Debe estar entre el 01/12/2026 y hoy')).toBeTruthy()
    await user.clear(date)
    await user.type(date, '2026-12-10')
    await user.click(dialog.getByRole('button', { name: 'Guardar' }))

    expect(await row.findByText('Presentado 10/12/2026')).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect((await rowOf('Cliente 1')).queryByText(/Presentado/)).toBeNull()
  })

  it("a click opens that client's report for that month, and the menu returns to the list", async () => {
    const { user, router, store } = setup([createClient(1), createClient(2)], '/clients?month=2026-10')
    await user.click(await screen.findByRole('button', { name: 'Ver 607 de Cliente 2' }))
    expect(await screen.findByRole('heading', { name: '607 de octubre de 2026' })).toBeTruthy()
    expect(router.state.location.pathname + router.state.location.search).toBe('/reports/607?month=2026-10')
    expect(store.getState().activeCompany.companyId).toBe(2)

    await user.click(screen.getByRole('button', { name: /Menú de usuario/ }))
    await user.click(screen.getByRole('link', { name: 'Mis clientes' }))
    expect(await screen.findByRole('heading', { name: 'Mis clientes' })).toBeTruthy()
  })

  it('the current month cannot be marked yet', async () => {
    setup([createClient(1), createClient(2)], '/clients?month=2026-12')
    const row = await rowOf('Cliente 1')
    expect(await row.findAllByText('Mes en curso')).toHaveLength(4)
    expect(row.queryByRole('button', { name: /Marcar/ })).toBeNull()
  })

  it("a client's failure is shown in its row and does not affect the others", async () => {
    setup([createClient(1), createClient(2)], '/clients')
    server.use(http.get(apiUrl('/companies/1/reports/606'), () => fail(503)))
    expect(await (await rowOf('Cliente 1')).findByText(/No disponible/)).toBeTruthy()
    expect((await rowOf('Cliente 2')).queryByText(/No disponible/)).toBeNull()
  })

  it('requests only the clients of the page and searches by name', async () => {
    const asked = new Set<string>()
    const { user } = setup(Array.from({ length: TABLE_PAGE_SIZE + 2 }, (_, index) => createClient(index + 1)))
    server.events.on('request:start', ({ request }) => {
      const id = /companies\/(\d+)\/tax-filings/.exec(request.url)?.[1]
      if (id) asked.add(id)
    })
    await screen.findByText('Cliente 1')
    expect(screen.queryByText('Cliente 12')).toBeNull()
    await waitFor(() => expect(asked.size).toBe(TABLE_PAGE_SIZE))
    await user.type(screen.getByLabelText('Buscar cliente'), 'cliente 12')
    expect(await screen.findByText('Cliente 12')).toBeTruthy()
    expect(screen.queryByText('Cliente 1')).toBeNull()
    server.events.removeAllListeners()
  })

  it('with a company of their own they start at the welcome page, which links to the list', async () => {
    const { router } = setup([createClient(1), createClient(2), createClient(3, 'OWNER')])
    expect((await screen.findByRole('link', { name: /Mis clientes/ })).getAttribute('href')).toBe('/clients')
    expect(router.state.location.pathname).toBe('/welcome')
  })

  it('someone who manages a single company does not have the screen', async () => {
    const { router } = setup([createClient(1), createClient(2, 'VIEWER')], '/clients')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(screen.queryByRole('link', { name: /Mis clientes/ })).toBeNull()
  })
})
