// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { clearAccountAction, recordAccountAction } from '@/services/auth/accountAction'
import { startAccountAction } from '@/services/auth/keycloak'
import { switchLanguage } from '@/shared/i18n'
import { renderPage } from '@/test/renderPage'
import { apiUrl, fail, ok, server } from '@/test/server'
import { ProfilePage } from './ProfilePage'

vi.mock('@/shared/i18n', async (original) => ({ ...await original<typeof import('@/shared/i18n')>(), switchLanguage: vi.fn(() => true) }))
vi.mock('@/services/auth/keycloak', () => ({ startAccountAction: vi.fn(async () => {}) }))

let me: Record<string, unknown>
let bodies: unknown[]

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  bodies = []
  me = { id: 'u1', firstName: 'Ana María', lastName: 'Pérez', email: 'ana@example.com', phone: '809-555-0100', avatarUrl: null,
    emailVerified: true, locale: '', timezone: '', status: 'ACTIVE', createdAt: '2026-03-05T12:00:00Z', updatedAt: null }
  server.use(
    http.get(apiUrl('/users/me'), () => ok(me)),
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    http.patch(apiUrl('/users/me'), async ({ request }) => {
      const body = await request.json() as { phone: string | null }
      bodies.push(body)
      me = { ...me, phone: body.phone }
      return ok(me)
    }),
  )
})
afterEach(() => {
  server.resetHandlers()
  clearAccountAction()
  vi.clearAllMocks()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const phoneInput = () => screen.findByLabelText<HTMLInputElement>('Teléfono')
const getSave = () => screen.getByRole<HTMLButtonElement>('button', { name: 'Guardar cambios' })

describe('ProfilePage', () => {
  it('shows the account data', async () => {
    renderPage('/profile', <ProfilePage />)
    expect(await screen.findByRole('heading', { name: 'Ana María Pérez' })).toBeTruthy()
    expect(screen.getByText('AP')).toBeTruthy()
    expect(screen.getByText('Verificado')).toBeTruthy()
    expect(screen.getByText('05/03/2026')).toBeTruthy()
    expect((await phoneInput()).value).toBe('809-555-0100')
    expect(getSave().disabled).toBe(true)
  })

  it('saves the phone and leaves the form without pending changes', async () => {
    renderPage('/profile', <ProfilePage />)
    const input = await phoneInput()
    await userEvent.clear(input)
    await userEvent.type(input, '829-555-0199')
    await userEvent.click(getSave())
    expect(await screen.findByText('Teléfono actualizado')).toBeTruthy()
    expect(bodies).toEqual([{ phone: '829-555-0199' }])
    expect(input.value).toBe('829-555-0199')
    expect(getSave().disabled).toBe(true)
  })

  it('empty removes the phone', async () => {
    renderPage('/profile', <ProfilePage />)
    await userEvent.clear(await phoneInput())
    await userEvent.click(getSave())
    await waitFor(() => expect(bodies).toEqual([{ phone: null }]))
  })

  it("does not send an invalid phone and shows the backend's field error", async () => {
    renderPage('/profile', <ProfilePage />)
    const input = await phoneInput()
    await userEvent.clear(input)
    await userEvent.type(input, '123')
    await userEvent.click(getSave())
    expect(await screen.findByText(/Debe ser un teléfono válido/)).toBeTruthy()
    expect(bodies).toEqual([])

    server.use(http.patch(apiUrl('/users/me'), () => fail(400, 'Error de validación', 'phone: Rechazado')))
    await userEvent.clear(input)
    await userEvent.type(input, '829-555-0199')
    await userEvent.click(getSave())
    expect(await screen.findByText('Rechazado')).toBeTruthy()
  })

  it('changes the password without leaving the page', async () => {
    server.use(http.post(apiUrl('/users/me/password'), () => ok(null)))
    renderPage('/profile', <ProfilePage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Cambiar contraseña' }))
    await userEvent.type(await screen.findByLabelText(/Contraseña actual/), 'clave-actual-123')
    await userEvent.type(screen.getByLabelText(/Nueva contraseña/), 'clave-nueva-4567')
    await userEvent.type(screen.getByLabelText(/Confirmar contraseña/), 'clave-nueva-4567')
    await userEvent.click(screen.getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText('Contraseña actualizada')).toBeTruthy()
    expect(screen.queryByLabelText(/Contraseña actual/)).toBeNull()
    expect(startAccountAction).not.toHaveBeenCalled()
  })

  it('the language selector does not appear while it is off', async () => {
    renderPage('/profile', <ProfilePage />)
    await phoneInput()
    expect(screen.queryByLabelText('Idioma')).toBeNull()
  })

  it('saves the language on the user, without touching the phone, and applies it', async () => {
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    renderPage('/profile', <ProfilePage />)
    await userEvent.selectOptions(await screen.findByLabelText('Idioma'), 'English')
    await waitFor(() => expect(switchLanguage).toHaveBeenCalledWith('en-US'))
    expect(bodies).toEqual([{ locale: 'en-US' }])
  })

  it("goes back to the company's language", async () => {
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    me = { ...me, locale: 'en-US' }
    renderPage('/profile', <ProfilePage />)
    const select = await screen.findByLabelText<HTMLSelectElement>('Idioma')
    expect(select.value).toBe('en-US')
    await userEvent.selectOptions(select, 'El de la empresa')
    await waitFor(() => expect(bodies).toEqual([{ locale: null }]))
    expect(screen.queryByText(/este navegador no permite/)).toBeNull()
  })

  it('if the language is not saved it warns and does not apply it', async () => {
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    server.use(http.patch(apiUrl('/users/me'), () => fail(503)))
    renderPage('/profile', <ProfilePage />)
    await userEvent.selectOptions(await screen.findByLabelText('Idioma'), 'English')
    expect(await screen.findByText(/El servicio no está disponible/)).toBeTruthy()
    expect(switchLanguage).not.toHaveBeenCalled()
  })

  it('with the phone unsaved it asks for confirmation before going to Keycloak', async () => {
    renderPage('/profile', <ProfilePage />)
    await userEvent.type(await phoneInput(), '1')
    await userEvent.click(screen.getByRole('button', { name: 'Cambiar nombre' }))
    expect(startAccountAction).not.toHaveBeenCalled()
    await userEvent.click(await screen.findByRole('button', { name: 'Descartar' }))
    expect(startAccountAction).toHaveBeenCalledWith('UPDATE_PROFILE')
  })

  it('if Keycloak cannot be opened it warns and allows retrying', async () => {
    vi.mocked(startAccountAction).mockRejectedValueOnce(new Error('sin red'))
    renderPage('/profile', <ProfilePage />)
    const button = await screen.findByRole<HTMLButtonElement>('button', { name: 'Cambiar nombre' })
    await userEvent.click(button)
    expect(await screen.findByText(/No fue posible conectar/)).toBeTruthy()
    expect(button.disabled).toBe(false)
  })

  it('shows the result only once on returning from Keycloak', async () => {
    recordAccountAction('success', 'UPDATE_PROFILE')
    const { unmount } = renderPage('/profile', <ProfilePage />)
    expect(await screen.findByText('Tu nombre se actualizó.')).toBeTruthy()
    unmount()
    renderPage('/profile', <ProfilePage />)
    await phoneInput()
    expect(screen.queryByText('Tu nombre se actualizó.')).toBeNull()
  })

  it('with a load error it allows retrying', async () => {
    server.use(http.get(apiUrl('/users/me'), () => fail(503), { once: true }))
    renderPage('/profile', <ProfilePage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Reintentar' }))
    expect(await phoneInput()).toBeTruthy()
  })
})
