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
import { logout } from '@/features/auth/keycloak'
import type { MembershipStatus, MyCompanyBody } from '@/shared/types/session'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'

vi.mock('@/features/auth/keycloak', () => ({
  initAuth: vi.fn(async (store: { dispatch: (action: unknown) => unknown }) => {
    store.dispatch(tokenReceived('token'))
    return true
  }),
  login: vi.fn(async () => {}),
  logout: vi.fn(async () => {}),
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
  it('sin empresas va a /welcome', async () => {
    useBackend([])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(await screen.findByText('Registrar mi empresa')).toBeTruthy()
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('con una empresa la activa automáticamente y la recuerda', async () => {
    useBackend([company(7)], { 7: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/team/))
    expect(store.getState().activeCompany.companyId).toBe(7)
    expect(localStorage.getItem('sanigest.lastCompanyId')).toBe('7')
    expect(await screen.findByRole('heading', { name: 'Empresa y equipo' })).toBeTruthy()
  })

  it('con varias y sin recordada va a /select-company', async () => {
    useBackend([company(1), company(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/select-company'))
    expect(store.getState().activeCompany.companyId).toBeNull()
    const item = await screen.findByRole('article', { name: 'Empresa 2' })
    expect(within(item).getByText('Administrador')).toBeTruthy()
    expect(within(item).getByRole('button', { name: 'Acceder a empresa' })).toBeTruthy()
  })

  it('usa la empresa recordada si sigue siendo válida', async () => {
    localStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([company(1), company(2)], { 2: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/team/))
    expect(store.getState().activeCompany.companyId).toBe(2)
  })

  it('ignora una empresa recordada inválida', async () => {
    localStorage.setItem('sanigest.lastCompanyId', '99')
    useBackend([company(1), company(2)])
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toBe('/select-company'))
    expect(store.getState().activeCompany.companyId).toBeNull()
  })

  it('una membresía SUSPENDED no cuenta', async () => {
    localStorage.setItem('sanigest.lastCompanyId', '2')
    useBackend([company(1), company(2, 'SUSPENDED')], { 1: ['MEMBERS_READ'] })
    const { router, store } = renderApp('/')
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/team/))
    expect(store.getState().activeCompany.companyId).toBe(1)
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

describe('RequirePermission', () => {
  it('muestra "Sin acceso" sin el permiso', async () => {
    useBackend([company(1)], { 1: ['CUSTOMERS_READ'] })
    renderApp('/customers/new')
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })

  it('muestra la página con el permiso', async () => {
    useBackend([company(1)], { 1: ['CUSTOMERS_CREATE'] })
    renderApp('/customers/new')
    expect(await screen.findByRole('heading', { name: 'Nuevo cliente' })).toBeTruthy()
  })
})

describe('sesión expirada', () => {
  it('muestra el aviso con "Iniciar sesión" sin redirigir', async () => {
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
