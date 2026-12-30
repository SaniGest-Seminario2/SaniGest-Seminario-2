// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { renderPage } from '@/test/renderPage'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { Provider } from 'react-redux'
import { render } from '@testing-library/react'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { AcceptInvitationPage } from './AcceptInvitationPage'

vi.mock('@/features/auth/keycloak', () => ({ initAuth: vi.fn(), login: vi.fn(), logout: vi.fn() }))

const ID = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'
const TOKEN = 'Abc_-' + 'x'.repeat(38)

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
let myInvitations: unknown[] = []
beforeEach(() => {
  sessionStorage.clear()
  localStorage.clear()
  myInvitations = []
  server.use(http.get(apiUrl('/users/me/invitations'), () => ok(myInvitations)))
})

/** Accepting requires checking "Acepto incorporarme a esta empresa". */
async function acceptWithConsent(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('checkbox', { name: 'Acepto incorporarme a esta empresa' }))
  await user.click(screen.getByRole('button', { name: 'Aceptar invitación' }))
}
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

function withPending() {
  sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({ invitationId: ID, token: TOKEN, savedAt: Date.now() }))
}

function acceptHandler(respond: () => Response, seen?: { url: string; body: unknown; authorization: string | null }[]) {
  return http.post(apiUrl('/invitations/:id/accept'), async ({ request }) => {
    seen?.push({ url: request.url, body: await request.json(), authorization: request.headers.get('Authorization') })
    return respond()
  })
}

const accepted = { invitationId: ID, membershipId: 'm1', companyId: 9, userId: 'u1', role: 'BILLER',
  membershipStatus: 'ACTIVE', invitationStatus: 'ACCEPTED', acceptedAt: '2026-12-15T14:00:00Z' }

describe('AcceptInvitationPage', () => {
  it('sin invitación pendiente dice que el enlace no es válido', async () => {
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    expect(await screen.findByText('El enlace no es válido o ya se usó.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver mis invitaciones' }).getAttribute('href')).toBe('/invitations')
  })

  it('no acepta automáticamente; al aceptar manda el token solo en el cuerpo', async () => {
    withPending()
    const seen: { url: string; body: unknown; authorization: string | null }[] = []
    server.use(acceptHandler(() => ok(accepted), seen))
    const user = userEvent.setup()
    const { router, store } = renderPage('/invitations/accept', <AcceptInvitationPage />)
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
    expect(seen).toHaveLength(0)

    await acceptWithConsent(user)
    expect(await screen.findByText('Aceptaste la invitación. Tu rol es Facturador.')).toBeTruthy()
    expect(seen).toHaveLength(1)
    expect(seen[0].body).toEqual({ token: TOKEN })
    expect(seen[0].url).toBe(apiUrl(`/invitations/${ID}/accept`))
    expect(seen[0].url).not.toContain(TOKEN)
    expect(seen[0].authorization).toBe('Bearer token')

    await user.click(screen.getByRole('button', { name: 'Ir a la empresa' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
    expect(store.getState().activeCompany.companyId).toBe(9)
  })

  it('403 explica las causas posibles', async () => {
    withPending()
    server.use(acceptHandler(() => fail(403)))
    const user = userEvent.setup()
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    await acceptWithConsent(user)
    expect((await screen.findByRole('alert')).textContent).toContain('Puede haber vencido, haber sido revocada o pertenecer a otro correo')
    expect(screen.queryByRole('button', { name: 'Aceptar invitación' })).toBeNull()
  })

  it('409 ofrece ir a mis empresas', async () => {
    withPending()
    server.use(acceptHandler(() => fail(409)))
    const user = userEvent.setup()
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    await acceptWithConsent(user)
    expect(await screen.findByText('Ya eres miembro de esta empresa o la invitación ya fue aceptada.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ir a mis empresas' })).toBeTruthy()
  })

  it('400 dice que el enlace está dañado', async () => {
    withPending()
    server.use(acceptHandler(() => fail(400, 'Error de validación', 'token: formato inválido')))
    const user = userEvent.setup()
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    await acceptWithConsent(user)
    expect(await screen.findByText('El enlace de invitación está incompleto o dañado.')).toBeTruthy()
  })

  it('504 ofrece reintentar y el reintento funciona', async () => {
    withPending()
    let calls = 0
    server.use(acceptHandler(() => (++calls === 1 ? new HttpResponse(null, { status: 504 }) : ok(accepted))))
    const user = userEvent.setup()
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    await acceptWithConsent(user)
    await user.click(await screen.findByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Aceptaste la invitación. Tu rol es Facturador.')).toBeTruthy()
    expect(calls).toBe(2)
  })

  it('rechazar llama a decline y muestra el mensaje', async () => {
    withPending()
    let declined = 0
    server.use(http.post(apiUrl(`/invitations/${ID}/decline`), () => {
      declined++
      return ok({ invitationId: ID, companyId: 9, status: 'DECLINED', declinedAt: null })
    }))
    const user = userEvent.setup()
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    await user.click(screen.getByRole('button', { name: 'Rechazar invitación' }))
    expect(await screen.findByRole('heading', { name: 'Invitación rechazada' })).toBeTruthy()
    expect(declined).toBe(1)
  })

  it('la casilla es obligatoria para aceptar', async () => {
    withPending()
    let calls = 0
    server.use(acceptHandler(() => { calls++; return ok(accepted) }))
    const user = userEvent.setup()
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    await user.click(screen.getByRole('button', { name: 'Aceptar invitación' }))
    expect(screen.getByText('Debes marcar la casilla para aceptar la invitación.')).toBeTruthy()
    const checkbox = screen.getByRole('checkbox', { name: 'Acepto incorporarme a esta empresa' })
    expect(checkbox.getAttribute('aria-invalid')).toBe('true')
    expect(calls).toBe(0)
    await user.click(checkbox)
    await user.click(screen.getByRole('button', { name: 'Aceptar invitación' }))
    await waitFor(() => expect(calls).toBe(1))
  })

  it('muestra empresa y rol si la invitación está en mis invitaciones', async () => {
    withPending()
    myInvitations = [{ invitationId: ID, companyId: 9, companyName: 'Caribe Solutions SRL', role: 'CASHIER',
      createdAt: null, expiresAt: null }]
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    expect(await screen.findByRole('heading', { name: 'Caribe Solutions SRL' })).toBeTruthy()
    expect(screen.getByText('Rol: Cajero')).toBeTruthy()
    expect(screen.queryByText(/Invitado por/)).toBeNull()
  })

  it('sin coincidencia se muestra sin datos de la empresa', async () => {
    withPending()
    myInvitations = [{ invitationId: '00000000-0000-4000-8000-000000000000', companyId: 1, companyName: 'Otra',
      createdAt: null, expiresAt: null, role: 'ADMIN' }]
    renderPage('/invitations/accept', <AcceptInvitationPage />)
    expect(await screen.findByText('Al aceptar, tendrás acceso a la empresa con el rol que te asignaron.')).toBeTruthy()
    await waitFor(() => expect(screen.queryByText('Otra')).toBeNull())
    expect(screen.getByRole('button', { name: 'Aceptar invitación' })).toBeTruthy()
  })

  it('toma la invitación del state de navegación antes que la del storage, y la quita del historial', async () => {
    sessionStorage.setItem('sanigest.pendingInvitation', JSON.stringify({
      invitationId: '00000000-0000-4000-8000-000000000000', token: 'B'.repeat(43), savedAt: Date.now() }))
    const seen: { url: string; body: unknown; authorization: string | null }[] = []
    server.use(acceptHandler(() => ok(accepted), seen))
    const store = makeStore()
    store.dispatch(tokenReceived('token'))
    const router = createMemoryRouter([{ path: '/invitations/accept', element: <AcceptInvitationPage /> }], {
      initialEntries: [{ pathname: '/invitations/accept', state: { invitation: { invitationId: ID, token: TOKEN } } }],
    })
    render(<Provider store={store}><RouterProvider router={router} /></Provider>)
    await waitFor(() => expect(router.state.location.state).toBeNull())
    const user = userEvent.setup()
    await acceptWithConsent(user)
    await waitFor(() => expect(seen).toHaveLength(1))
    expect(seen[0].url).toBe(apiUrl(`/invitations/${ID}/accept`))
    expect(seen[0].body).toEqual({ token: TOKEN })
    // The one in storage was not consumed: it is still available for its own flow.
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).not.toBeNull()
  })

  it('desde "mis invitaciones" acepta sin token, con un cuerpo vacío', async () => {
    const seen: { url: string; body: unknown; authorization: string | null }[] = []
    server.use(acceptHandler(() => ok(accepted), seen))
    const store = makeStore()
    store.dispatch(tokenReceived('token'))
    const router = createMemoryRouter([{ path: '/invitations/accept', element: <AcceptInvitationPage /> }], {
      initialEntries: [{ pathname: '/invitations/accept', state: { invitation: { invitationId: ID } } }],
    })
    render(<Provider store={store}><RouterProvider router={router} /></Provider>)
    await acceptWithConsent(userEvent.setup())
    expect(await screen.findByText('Aceptaste la invitación. Tu rol es Facturador.')).toBeTruthy()
    expect(seen).toHaveLength(1)
    expect(seen[0].body).toEqual({})
  })
})
