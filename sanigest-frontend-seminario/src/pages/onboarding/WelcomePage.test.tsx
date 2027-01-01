// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import type { MyCompanyBody } from '@/types/membership'
import { apiUrl, ok, server } from '@/test/server'
import { renderPage } from '@/test/renderPage'
import { WelcomePage } from './WelcomePage'

vi.mock('@/services/auth/keycloak', () => ({ initAuth: vi.fn(), login: vi.fn(), logout: vi.fn() }))

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  localStorage.clear()
  server.use(
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    http.get(apiUrl('/users/me/invitations'), () => ok([])),
  )
})
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const createCompany = (companyId: number, companyName = `Empresa ${companyId}`, joinedAt = '2026-01-10T14:00:00Z'): MyCompanyBody =>
  ({ companyId, companyName, membershipId: `m-${companyId}`, role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt, language: 'es-DO', country: 'DO' })

describe('WelcomePage', () => {
  it('without companies it only offers registering one and logging out', async () => {
    renderPage('/welcome', <WelcomePage />)
    expect((await screen.findByRole('link', { name: /Registrar mi empresa/ })).getAttribute('href')).toBe('/companies/new')
    expect(screen.getAllByRole('link')).toHaveLength(1)
    expect(screen.getByRole('button', { name: 'Cerrar sesión' })).toBeTruthy()
    expect(screen.queryByText(/Unirme|asesor|demostración/i)).toBeNull()
  })

  it('a suspended membership is not listed', async () => {
    server.use(http.get(apiUrl('/users/me/companies'), () => ok([{ ...createCompany(1), membershipStatus: 'SUSPENDED' }])))
    renderPage('/welcome', <WelcomePage />)
    expect(await screen.findByRole('link', { name: /Registrar mi empresa/ })).toBeTruthy()
    expect(screen.queryByRole('article')).toBeNull()
  })

  it('shows each company with role and joining date; two with the same name are not grouped', async () => {
    server.use(http.get(apiUrl('/users/me/companies'), () =>
      ok([createCompany(1, 'Caribe SRL', '2026-03-05T12:00:00Z'), createCompany(2, 'Caribe SRL')])))
    const { router, store } = renderPage('/welcome', <WelcomePage />)
    const items = await screen.findAllByRole('article', { name: 'Caribe SRL' })
    expect(items).toHaveLength(2)
    expect(within(items[0]).getByText('Administrador · Miembro desde 05/03/2026')).toBeTruthy()
    expect(within(items[1]).getByText('Administrador · Miembro desde 10/01/2026')).toBeTruthy()
    expect(screen.queryByRole('searchbox')).toBeNull()
    expect(screen.getByRole('link', { name: /Registrar otra empresa/ }).getAttribute('href')).toBe('/companies/new')
    expect(screen.getByRole('button', { name: 'Cerrar sesión' })).toBeTruthy()

    await userEvent.click(within(items[1]).getByRole('button', { name: 'Acceder a empresa' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(store.getState().activeCompany.companyId).toBe(2)
  })

  it('with more than 6 companies it shows the search box', async () => {
    server.use(http.get(apiUrl('/users/me/companies'), () => ok([1, 2, 3, 4, 5, 6, 7].map((id) => createCompany(id)))))
    renderPage('/welcome', <WelcomePage />)
    const search = await screen.findByRole('searchbox', { name: 'Buscar empresa' })
    await userEvent.type(search, 'Empresa 7')
    expect(screen.getAllByRole('article')).toHaveLength(1)
  })

  it('shows the pending invitations with their actions', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([
      { invitationId: 'x', companyId: 1, companyName: 'Colmado Uno', role: 'CASHIER', createdAt: '2026-12-15T14:03:00Z', expiresAt: '2026-12-17T14:03:00Z' },
      { invitationId: 'y', companyId: 2, companyName: 'Colmado Dos', role: 'ADMIN', createdAt: '2026-12-15T14:03:00Z', expiresAt: '2026-12-17T14:03:00Z' },
    ])))
    renderPage('/welcome', <WelcomePage />)
    expect(await screen.findByText(/Tienes 2 invitaciones pendientes/)).toBeTruthy()
    expect(screen.getByRole('article', { name: 'Colmado Uno' })).toBeTruthy()
    expect(screen.getAllByRole('button', { name: 'Aceptar' })).toHaveLength(2)
  })
})
