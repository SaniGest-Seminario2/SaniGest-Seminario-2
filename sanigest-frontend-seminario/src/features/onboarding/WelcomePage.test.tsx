// @vitest-environment jsdom
import { screen } from '@testing-library/react'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { apiUrl, ok, server } from '@/test/server'
import { renderPage } from '@/test/renderPage'
import { WelcomePage } from './WelcomePage'

vi.mock('@/features/auth/keycloak', () => ({ initAuth: vi.fn(), login: vi.fn(), logout: vi.fn() }))

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

describe('WelcomePage', () => {
  it('solo ofrece registrar empresa, unirse (a /invitations) y cerrar sesión', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([])))
    renderPage('/welcome', <WelcomePage />)
    expect(screen.getByRole('link', { name: /Registrar mi empresa/ }).getAttribute('href')).toBe('/companies/new')
    expect(screen.getByRole('link', { name: /Unirme a una empresa/ }).getAttribute('href')).toBe('/invitations')
    expect(screen.getByRole('button', { name: 'Cerrar sesión' })).toBeTruthy()
    expect(screen.getAllByRole('link')).toHaveLength(2)
    expect(screen.queryByText(/asesor|demostración/i)).toBeNull()
  })

  it('avisa si hay invitaciones pendientes', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([{ invitationId: 'x' }, { invitationId: 'y' }])))
    renderPage('/welcome', <WelcomePage />)
    expect(await screen.findByText(/Tienes 2 invitaciones pendientes/)).toBeTruthy()
  })
})
