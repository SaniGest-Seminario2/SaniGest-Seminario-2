// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { clearAccountAction, recordAccountAction } from '@/features/auth/accountAction'
import { tokenReceived } from '@/features/auth/authSlice'
import { initAuth, logout, signIn } from '@/features/auth/keycloak'
import type { MembershipStatus, MyCompanyBody } from '@/shared/types/session'
import { switchLanguage } from '@/shared/i18n'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'

vi.mock('@/shared/i18n', async (original) => ({ ...await original<typeof import('@/shared/i18n')>(), switchLanguage: vi.fn(() => false) }))
vi.mock('@/features/auth/keycloak', () => ({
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

function company(companyId: number, membershipStatus: MembershipStatus = 'ACTIVE'): MyCompanyBody {
  return { companyId, companyName: `Empresa ${companyId}`, membershipId: `m-${companyId}`, role: 'ADMIN', membershipStatus, joinedAt: null }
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
  server.resetHandlers()
  vi.clearAllMocks()
})
afterAll(() => server.close())

describe('SessionGate', () => {
  it('al volver de cambiar el nombre en Keycloak regresa al perfil con la empresa de la pestaña', async () => {
    useBackend([company(7)], { 7: ['MEMBERS_READ'] })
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

  it('aplica el idioma del usuario y, mientras recarga, no sigue con el arranque', async () => {
    useBackend([])
    vi.mocked(switchLanguage).mockReturnValueOnce(true)
    const { router } = renderApp('/')
    await waitFor(() => expect(switchLanguage).toHaveBeenCalledWith('es-DO'))
    expect(await screen.findByText('Iniciando sesión…')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/')
  })

  it('sin empresas va a /welcome', async () => {
    useBackend([])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(await screen.findByText('Registrar mi empresa')).toBeTruthy()
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('con una sola empresa también empieza en la bienvenida; al elegirla entra y se recuerda en la pestaña', async () => {
    useBackend([company(7)], { 7: ['MEMBERS_READ'] })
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

  it('con varias y sin recordada va a /welcome', async () => {
    useBackend([company(1), company(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(store.getState().activeCompany.companyId).toBeNull()
    const item = await screen.findByRole('article', { name: 'Empresa 2' })
    expect(within(item).getByText('Administrador')).toBeTruthy()
    expect(within(item).getByRole('button', { name: 'Acceder a empresa' })).toBeTruthy()
  })

  it('al recargar vuelve a la empresa de la pestaña si sigue siendo válida', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([company(1), company(2)], { 2: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/team/))
    expect(store.getState().activeCompany.companyId).toBe(2)
  })

  it('ignora una empresa recordada inválida', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '99')
    useBackend([company(1), company(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('una membresía SUSPENDED no cuenta', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([company(1), company(2, 'SUSPENDED')])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(await screen.findByRole('article', { name: 'Empresa 1' })).toBeTruthy()
    expect(screen.queryByRole('article', { name: 'Empresa 2' })).toBeNull()
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('no redirige desde /invitations/accept aunque no haya empresa', async () => {
    useBackend([company(1), company(2)])
    const { router } = renderApp('/invitations/accept')
    expect(await screen.findByText('El enlace no es válido o ya se usó.')).toBeTruthy()
    expect(router.state.location.pathname).toBe('/invitations/accept')
  })

  it('con una invitación pendiente va a aceptarla sin pedir empresa', async () => {
    sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({
      invitationId: '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f', token: 'A'.repeat(43), savedAt: Date.now(),
    }))
    useBackend([company(1), company(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/invitations/accept'))
    expect(await screen.findByRole('button', { name: 'Aceptar invitación' })).toBeTruthy()
    expect(store.getState().activeCompany.companyId).toBeNull()
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
  })

  it('al abrir el enlace de una invitación ofrece crear cuenta o entrar antes de ir a Keycloak', async () => {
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

  it('si no se puede ir a Keycloak desde la invitación, avisa y permite reintentar', async () => {
    sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({
      invitationId: '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f', token: 'A'.repeat(43), savedAt: Date.now(),
    }))
    vi.mocked(signIn).mockRejectedValueOnce(new Error('sin red'))
    renderApp('/invitations/accept')
    await userEvent.click(screen.getByRole('button', { name: 'Ya tengo cuenta' }))
    expect((await screen.findByRole('alert')).textContent).toContain('No fue posible conectar')
    expect(screen.getByRole('button', { name: 'Ya tengo cuenta' }).hasAttribute('disabled')).toBe(false)
  })

  it('bootstrap 409 muestra el mensaje y permite cerrar sesión', async () => {
    server.use(http.post(apiUrl('/users/me/bootstrap'), () => fail(409)))
    renderApp('/')
    expect(await screen.findByText('Tu correo ya está asociado a otra cuenta. Contacta al administrador.')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Reintentar' })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Cerrar sesión' }))
    expect(logout).toHaveBeenCalledTimes(1)
  })

  it('bootstrap 503 permite reintentar', async () => {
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

describe('inicio según el rol', () => {
  const READS = ['COMPANY_READ', 'INVOICES_READ']
  it.each([
    ['ACCOUNTANT', [...READS, 'REPORTS_READ', 'EXPENSES_READ', 'CASH_SESSIONS_READ'], '/dashboard'],
    ['CASHIER', [...READS, 'PAYMENTS_CREATE'], '/cash'],
    ['SELLER', [...READS, 'PAYMENTS_CREATE', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ'], '/pos'],
    ['BILLER', [...READS, 'INVOICES_CREATE'], '/invoices'],
    ['PURCHASING_MANAGER', ['COMPANY_READ', 'PURCHASES_READ'], '/purchases'],
    ['sin módulos', ['COMPANY_READ'], '/team/company'],
  ])('%s', async (_role, permissions, path) => {
    for (const name of ['DASHBOARD', 'CASH', 'INVOICES', 'PURCHASES']) vi.stubEnv(`VITE_FEATURE_${name}`, 'true')
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([company(1)], { 1: permissions })
    server.use(http.get(apiUrl('/companies/1/*'), ({ request }) => (request.url.endsWith('/permissions/me') ? undefined : fail(503))))
    const { router } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe(path))
    vi.unstubAllEnvs()
  })
})

describe('RequirePermission', () => {
  it('muestra "Sin acceso" sin el permiso', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([company(1)], { 1: ['CUSTOMERS_READ'] })
    renderApp('/customers/new')
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })

  it('muestra la página con el permiso', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([company(1)], { 1: ['CUSTOMERS_CREATE'] })
    renderApp('/customers/new')
    expect(await screen.findByRole('heading', { name: 'Nuevo cliente' })).toBeTruthy()
  })
})

describe('sesión expirada', () => {
  it('muestra el aviso con "Iniciar sesión" sin redirigir', async () => {
    sessionStorage.setItem('sanigest.lastCompanyId', '1')
    useBackend([company(1)], { 1: ['MEMBERS_READ'] })
    const { store, router } = renderApp('/team')
    await screen.findByRole('heading', { name: 'Empresa y equipo' })
    const { sessionExpired } = await import('@/features/auth/authSlice')
    store.dispatch(sessionExpired())
    expect(await screen.findByRole('heading', { name: 'Tu sesión expiró' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Iniciar sesión' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/team/members')
  })
})
