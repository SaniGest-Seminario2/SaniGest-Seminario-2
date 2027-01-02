// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { clearAccountAction, recordAccountAction } from '@/services/auth/accountAction'
import { tokenReceived } from '@/store/slices/authSlice'
import { initAuth, logout, signIn } from '@/services/auth/keycloak'
import type { MembershipStatus, MyCompanyBody } from '@/types/membership'
import { switchLanguage } from '@/shared/i18n'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'

vi.mock('@/shared/i18n', async (original) => ({ ...await original<typeof import('@/shared/i18n')>(), switchLanguage: vi.fn(() => false) }))
vi.mock('@/services/auth/keycloak', () => ({
  initAuth: vi.fn(async (store: { dispatch: (action: unknown) => unknown }) => {
    store.dispatch(tokenReceived('token'))
    return true
  }),
  login: vi.fn(async () => {}),
  logout: vi.fn(async () => {}),
  signIn: vi.fn(async () => {}),
}))

const user = { id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com', phone: null, avatarUrl: null,
  emailVerified: true, locale: 'es-DO', timezone: 'America/Santo_Domingo', status: 'ACTIVE', createdAt: null, updatedAt: null }

function createCompany(companyId: number, membershipStatus: MembershipStatus = 'ACTIVE'): MyCompanyBody {
  return { companyId, companyName: `Empresa ${companyId}`, membershipId: `m-${companyId}`, role: 'ADMIN', membershipStatus, joinedAt: '2026-01-10T14:00:00Z', language: 'es-DO', country: 'DO' }
}

function useBackend(companies: MyCompanyBody[], permissions: Record<number, string[]> = {}) {
  server.use(
    http.post(apiUrl('/users/me/bootstrap'), () => ok(user)),
    http.get(apiUrl('/users/me/companies'), () => ok(companies)),
    http.get(apiUrl('/users/me/invitations'), () => ok([])),
    http.get(apiUrl('/users/me'), () => ok(user)),
    http.get(apiUrl('/companies/:id/members'), () => ok({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    permissionsHandler(permissions),
  )
}

function renderApp(path = '/') {
  const store = makeStore()
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { store, router }
}

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  localStorage.clear()
  sessionStorage.clear()
})
afterEach(() => {
  vi.unstubAllEnvs()
  server.resetHandlers()
  vi.clearAllMocks()
})
afterAll(() => server.close())

describe('SessionGate', () => {
  it("on returning from changing the name in Keycloak it goes back to the profile with the tab's company", async () => {
    useBackend([createCompany(7)], { 7: ['MEMBERS_READ'] })
    const { store: first } = renderApp('/')
    await userEvent.click(within(await screen.findByRole('article', { name: 'Empresa 7' })).getByRole('button'))
    await waitFor(() => expect(first.getState().activeCompany.companyId).toBe(7))
    cleanup()

    recordAccountAction('success', 'UPDATE_PROFILE')
    const { router } = renderApp('/')
    expect(await screen.findByText('Tu nombre se actualizó.')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/profile')
    clearAccountAction()
  })

  it("applies the user's language and, while reloading, does not continue with the startup", async () => {
    useBackend([])
    vi.mocked(switchLanguage).mockReturnValueOnce(true)
    const { router } = renderApp('/')
    await waitFor(() => expect(switchLanguage).toHaveBeenCalledWith('es-DO'))
    expect(await screen.findByText('Iniciando sesión…')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/')
  })

  it.each([
    ['', 'en-US', "the company's, if the user has not chosen one"],
    ['es-DO', 'es-DO', "the user's, even if the company's is another"],
  ])('with the user locale "%s" the language is %s: %s', async (locale, expected) => {
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    sessionStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([createCompany(1), { ...createCompany(2), language: 'en-US' }], { 2: ['MEMBERS_READ'] })
    server.use(
      http.post(apiUrl('/users/me/bootstrap'), () => ok({ ...user, locale })),
      http.get(apiUrl('/users/me'), () => ok({ ...user, locale })),
    )
    renderApp('/')
    expect(await screen.findByRole('heading', { name: 'Empresa y equipo' })).toBeTruthy()
    await waitFor(() => expect(switchLanguage).toHaveBeenLastCalledWith(expected))
  })

  it('without companies it goes to /welcome', async () => {
    useBackend([])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(await screen.findByText('Registrar mi empresa')).toBeTruthy()
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('with a single company it also starts at the welcome page; on choosing it, it enters and is remembered in the tab', async () => {
    useBackend([createCompany(7)], { 7: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    const item = await screen.findByRole('article', { name: 'Empresa 7' })
    expect(router.state.location.pathname).toBe('/welcome')
    expect(store.getState().activeCompany.companyId).toBeNull()
    expect(screen.getByRole('link', { name: /Registrar otra empresa/ })).toBeTruthy()
    await userEvent.click(within(item).getByRole('button', { name: 'Acceder a empresa' }))
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/team/))
    expect(store.getState().activeCompany.companyId).toBe(7)
    expect(sessionStorage.getItem('sanigest.lastCompanyId')).toBe('7')
    expect(await screen.findByRole('heading', { name: 'Empresa y equipo' })).toBeTruthy()
  })

  it('with several and none remembered it goes to /welcome', async () => {
    useBackend([createCompany(1), createCompany(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(store.getState().activeCompany.companyId).toBeNull()
    const item = await screen.findByRole('article', { name: 'Empresa 2' })
    expect(within(item).getByText(/^Administrador/)).toBeTruthy()
    expect(within(item).getByRole('button', { name: 'Acceder a empresa' })).toBeTruthy()
  })

  it("on reload it goes back to the tab's company if it is still valid", async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([createCompany(1), createCompany(2)], { 2: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/team/))
    expect(store.getState().activeCompany.companyId).toBe(2)
  })

  it('ignores an invalid remembered company', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '99')
    useBackend([createCompany(1), createCompany(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('a SUSPENDED membership does not count', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([createCompany(1), createCompany(2, 'SUSPENDED')])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(await screen.findByRole('article', { name: 'Empresa 1' })).toBeTruthy()
    expect(screen.queryByRole('article', { name: 'Empresa 2' })).toBeNull()
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('does not redirect from /invitations/accept even without a company', async () => {
    useBackend([createCompany(1), createCompany(2)])
    const { router } = renderApp('/invitations/accept')
    expect(await screen.findByText('El enlace no es válido o ya se usó.')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/invitations/accept')
  })

  it('with a pending invitation it goes to accept it without asking for a company', async () => {
    sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({
      invitationId: '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f', token: 'A'.repeat(43), savedAt: Date.now(),
    }))
    useBackend([createCompany(1), createCompany(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/invitations/accept'))
    expect(await screen.findByRole('button', { name: 'Aceptar invitación' })).toBeTruthy()
    expect(store.getState().activeCompany.companyId).toBeNull()
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
  })

  it('on opening an invitation link it offers creating an account or logging in before going to Keycloak', async () => {
    sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({
      invitationId: '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f', token: 'A'.repeat(43), savedAt: Date.now(),
    }))
    renderApp('/invitations/accept')
    expect(screen.getByRole('heading', { name: 'Te invitaron a una empresa' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Ya tengo cuenta' })).toBeTruthy()
    expect(initAuth).not.toHaveBeenCalled()
    await userEvent.click(screen.getByRole('button', { name: 'Crear cuenta' }))
    expect(signIn).toHaveBeenCalledWith('register')
    // It is still stored for the return from Keycloak.
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).not.toBeNull()
  })

  it('if it cannot go to Keycloak from the invitation, it warns and allows retrying', async () => {
    sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({
      invitationId: '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f', token: 'A'.repeat(43), savedAt: Date.now(),
    }))
    vi.mocked(signIn).mockRejectedValueOnce(new Error('sin red'))
    renderApp('/invitations/accept')
    await userEvent.click(screen.getByRole('button', { name: 'Ya tengo cuenta' }))
    expect((await screen.findByRole('alert')).textContent).toContain('No fue posible conectar')
    expect(screen.getByRole('button', { name: 'Ya tengo cuenta' }).hasAttribute('disabled')).toBe(false)
  })

  it('bootstrap 409 shows the message and allows logging out', async () => {
    server.use(http.post(apiUrl('/users/me/bootstrap'), () => fail(409)))
    renderApp('/')
    expect(await screen.findByText('Tu correo ya está asociado a otra cuenta. Contacta al administrador.')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Reintentar' })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Cerrar sesión' }))
    expect(logout).toHaveBeenCalledTimes(1)
  })

  it('bootstrap 503 allows retrying', async () => {
    let calls = 0
    server.use(
      http.post(apiUrl('/users/me/bootstrap'), () => (++calls === 1 ? fail(503) : ok(user))),
      http.get(apiUrl('/users/me/companies'), () => ok([])),
    )
    const { router } = renderApp('/')
    await userEvent.click(await screen.findByRole('button', { name: 'Reintentar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
  })
})

describe('address the tab was opened with', () => {
  /** As `main.tsx` leaves it before Keycloak returns to `/`. */
  const openedWith = (path: string) => sessionStorage.setItem('sanigest.returnPath', JSON.stringify({ path, savedAt: Date.now() }))

  it('a link in another tab opens its page, in the company of the tab it comes from', async () => {
    openedWith('/team/members?q=ana')
    localStorage.setItem('sanigest.companyInUseId', '2')
    useBackend([createCompany(1), createCompany(2)], { 2: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    expect(await screen.findByRole('heading', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(router.state.location.pathname + router.state.location.search).toBe('/team/members?q=ana')
    expect(store.getState().activeCompany.companyId).toBe(2)
    expect(sessionStorage.getItem('sanigest.returnPath')).toBeNull()
  })

  it("on reload it stays on its page, in the tab's own company", async () => {
    openedWith('/customers/new')
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    localStorage.setItem('sanigest.companyInUseId', '2')
    useBackend([createCompany(1), createCompany(2)], { 1: ['CUSTOMERS_CREATE'] })
    const { router, store } = renderApp('/')
    expect(await screen.findByRole('heading', { name: 'Nuevo cliente' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/customers/new')
    expect(store.getState().activeCompany.companyId).toBe(1)
  })

  it('without a link, a new tab still asks for the company', async () => {
    localStorage.setItem('sanigest.companyInUseId', '2')
    useBackend([createCompany(1), createCompany(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it.each([null, '99'])('a link without a company it can use (%s) goes to the welcome page', async (inUse) => {
    openedWith('/customers/new')
    if (inUse) localStorage.setItem('sanigest.companyInUseId', inUse)
    useBackend([createCompany(1), createCompany(2)])
    const { router } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
  })
})

describe('home depending on the role', () => {
  const READS = ['COMPANY_READ', 'INVOICES_READ']
  it.each([
    ['ACCOUNTANT', [...READS, 'REPORTS_READ', 'EXPENSES_READ', 'CASH_SESSIONS_READ'], '/dashboard'],
    ['CASHIER', [...READS, 'PAYMENTS_CREATE'], '/cash'],
    ['SELLER', [...READS, 'PAYMENTS_CREATE', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ'], '/pos'],
    ['BILLER', [...READS, 'INVOICES_CREATE'], '/invoices'],
    ['PURCHASING_MANAGER', ['COMPANY_READ', 'PURCHASES_READ'], '/purchases'],
    ['no modules', ['COMPANY_READ'], '/team/company'],
  ])('%s', async (_role, permissions, path) => {
    for (const name of ['DASHBOARD', 'CASH', 'INVOICES', 'PURCHASES']) vi.stubEnv(`VITE_FEATURE_${name}`, 'true')
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([createCompany(1)], { 1: permissions })
    server.use(http.get(apiUrl('/companies/1/*'), ({ request }) => (request.url.endsWith('/permissions/me') ? undefined : fail(503))))
    const { router } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe(path))
    vi.unstubAllEnvs()
  })
})

describe('RequirePermission', () => {
  it('shows "Sin acceso" without the permission', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([createCompany(1)], { 1: ['CUSTOMERS_READ'] })
    renderApp('/customers/new')
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })

  it('shows the page with the permission', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([createCompany(1)], { 1: ['CUSTOMERS_CREATE'] })
    renderApp('/customers/new')
    expect(await screen.findByRole('heading', { name: 'Nuevo cliente' })).toBeTruthy()
  })
})

describe('expired session', () => {
  it('shows the notice with "Iniciar sesión" without redirecting', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([createCompany(1)], { 1: ['MEMBERS_READ'] })
    const { store, router } = renderApp('/team')
    await screen.findByRole('heading', { name: 'Empresa y equipo' })
    const { sessionExpired } = await import('@/store/slices/authSlice')
    store.dispatch(sessionExpired())
    expect(await screen.findByRole('heading', { name: 'Tu sesión expiró' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Iniciar sesión' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/team/members')
  })
})
