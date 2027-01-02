// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { renderPage } from '@/test/renderPage'
import { MyInvitationsPage } from './MyInvitationsPage'

vi.mock('@/services/auth/keycloak', () => ({ initAuth: vi.fn(), login: vi.fn(), logout: vi.fn() }))

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  server.use(http.get(apiUrl('/users/me'), () => ok({ id: 'u1', email: 'ana@example.com' })))
})
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const ID = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'
const invitation = { invitationId: ID, companyId: 5, companyName: 'Distribuidora La Económica', role: 'CASHIER',
  createdAt: '2026-12-15T14:03:00Z', expiresAt: '2026-12-17T14:03:00Z' }

describe('MyInvitationsPage', () => {
  it('lists the invitations with role and dates in Dominican time', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([invitation])))
    renderPage('/invitations', <MyInvitationsPage />)
    expect(await screen.findByRole('heading', { name: 'Distribuidora La Económica' })).toBeTruthy()
    expect(screen.getByText('Cajero')).toBeTruthy()
    expect(screen.getByText('15/12/2026 10:03 a. m.')).toBeTruthy()
    expect(screen.getByText('17/12/2026 10:03 a. m.')).toBeTruthy()
  })

  it('without invitations it shows the empty state with a link to register a company', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([])))
    renderPage('/invitations', <MyInvitationsPage />)
    expect(await screen.findByText('No tienes invitaciones pendientes')).toBeTruthy()
    expect(await screen.findByText('Pide al administrador de la empresa que te invite a ana@example.com.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Registrar empresa' }).getAttribute('href')).toBe('/companies/new')
  })

  it('rejects only after confirming and refreshes the list', async () => {
    let declined = 0
    let list = [invitation]
    server.use(
      http.get(apiUrl('/users/me/invitations'), () => ok(list)),
      http.post(apiUrl(`/invitations/${ID}/decline`), () => {
        declined++
        list = []
        return ok({ invitationId: ID, companyId: 5, status: 'DECLINED', declinedAt: null })
      }),
    )
    const user = userEvent.setup()
    renderPage('/invitations', <MyInvitationsPage />)
    await user.click(await screen.findByRole('button', { name: 'Rechazar' }))
    expect(declined).toBe(0)
    const confirm = screen.getByRole('group', { name: 'Confirmar rechazo' })
    await user.click(within(confirm).getByRole('button', { name: 'Sí, rechazar' }))
    await waitFor(() => expect(declined).toBe(1))
    expect(await screen.findByText('Rechazaste la invitación de Distribuidora La Económica.')).toBeTruthy()
    expect(await screen.findByText('No tienes invitaciones pendientes')).toBeTruthy()
  })

  it('cancelling the confirmation does not reject; 403 says it is no longer available', async () => {
    server.use(
      http.get(apiUrl('/users/me/invitations'), () => ok([invitation])),
      http.post(apiUrl(`/invitations/${ID}/decline`), () => fail(403)),
    )
    const user = userEvent.setup()
    renderPage('/invitations', <MyInvitationsPage />)
    await user.click(await screen.findByRole('button', { name: 'Rechazar' }))
    await user.click(screen.getByRole('button', { name: 'Cancelar' }))
    expect(screen.queryByRole('group', { name: 'Confirmar rechazo' })).toBeNull()
    await user.click(screen.getByRole('button', { name: 'Rechazar' }))
    await user.click(screen.getByRole('button', { name: 'Sí, rechazar' }))
    expect(await screen.findByText('Esta invitación ya no está disponible.')).toBeTruthy()
  })

  it('a valid pasted link navigates to accept with the invitation in the state, without a token in the URL', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([])))
    const user = userEvent.setup()
    const { router } = renderPage('/invitations', <MyInvitationsPage />)
    const token = 'Abc_-' + 'x'.repeat(38)
    await user.type(screen.getByLabelText('Pega el enlace de tu invitación'),
      `http://localhost:3000/invitations/accept#invitationId=${ID}&token=${token}`)
    await user.click(screen.getByRole('button', { name: 'Continuar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/invitations/accept'))
    expect(router.state.location.search).toBe('')
    expect(router.state.location.hash).toBe('')
    expect(router.state.location.state).toEqual({ invitation: { invitationId: ID, token } })
  })

  it.each([
    ['text that is not a URL', 'hola'],
    ['another path', `http://localhost:3000/team?invitationId=${ID}&token=${'x'.repeat(43)}`],
    ['incomplete token', `http://localhost:3000/invitations/accept?invitationId=${ID}&token=abc`],
  ])('an invalid link (%s) shows the message and does not navigate', async (_name, link) => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([])))
    const user = userEvent.setup()
    const { router } = renderPage('/invitations', <MyInvitationsPage />)
    const input = screen.getByLabelText('Pega el enlace de tu invitación')
    await user.type(input, link)
    await user.click(screen.getByRole('button', { name: 'Continuar' }))
    expect(screen.getByText('El enlace no es válido. Cópialo completo desde el correo.')).toBeTruthy()
    expect(input.getAttribute('aria-invalid')).toBe('true')
    expect(router.state.location.pathname).toBe('/invitations')
  })

  it('"Aceptar" leads to the acceptance page without a token', async () => {
    server.use(http.get(apiUrl('/users/me/invitations'), () => ok([invitation])))
    const user = userEvent.setup()
    const { router } = renderPage('/invitations', <MyInvitationsPage />)
    await user.click(await screen.findByRole('button', { name: 'Aceptar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/invitations/accept'))
    expect(router.state.location.state).toEqual({ invitation: { invitationId: ID } })
  })
})
