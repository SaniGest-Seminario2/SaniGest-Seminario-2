// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import type { MyCompanyBody } from '@/shared/types/session'
import { apiUrl, ok, server } from '@/test/server'
import { renderPage } from '@/test/renderPage'
import { SelectCompanyPage } from './SelectCompanyPage'

vi.mock('@/features/auth/keycloak', () => ({ initAuth: vi.fn(), login: vi.fn(), logout: vi.fn() }))

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => localStorage.clear())
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const company = (companyId: number, companyName = `Empresa ${companyId}`, joinedAt: string | null = null): MyCompanyBody =>
  ({ companyId, companyName, membershipId: `m-${companyId}`, role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt })

describe('SelectCompanyPage', () => {
  it('muestra cada empresa con rol y fecha de ingreso; dos con el mismo nombre no se agrupan', async () => {
    server.use(http.get(apiUrl('/users/me/companies'), () =>
      ok([company(1, 'Caribe SRL', '2026-03-05T12:00:00Z'), company(2, 'Caribe SRL')])))
    const { router, store } = renderPage('/select-company', <SelectCompanyPage />)
    const items = await screen.findAllByRole('article', { name: 'Caribe SRL' })
    expect(items).toHaveLength(2)
    expect(within(items[0]).getByText('Administrador · Miembro desde 05/03/2026')).toBeTruthy()
    expect(within(items[1]).getByText('Administrador')).toBeTruthy()
    expect(screen.queryByRole('searchbox')).toBeNull()
    expect(screen.getByRole('link', { name: 'Registrar otra empresa' }).getAttribute('href')).toBe('/companies/new')
    expect(screen.getByRole('button', { name: 'Cerrar sesión' })).toBeTruthy()

    await userEvent.click(within(items[1]).getByRole('button', { name: 'Acceder a empresa' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(store.getState().activeCompany.companyId).toBe(2)
  })

  it('con más de 6 empresas muestra el buscador', async () => {
    server.use(http.get(apiUrl('/users/me/companies'), () => ok([1, 2, 3, 4, 5, 6, 7].map((id) => company(id)))))
    renderPage('/select-company', <SelectCompanyPage />)
    const search = await screen.findByRole('searchbox', { name: 'Buscar empresa' })
    await userEvent.type(search, 'Empresa 7')
    expect(screen.getAllByRole('article')).toHaveLength(1)
  })
})
