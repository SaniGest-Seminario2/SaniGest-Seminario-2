// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { clearAccountAction, recordAccountAction } from '@/features/auth/accountAction'
import { startAccountAction } from '@/features/auth/keycloak'
import { switchLanguage } from '@/shared/i18n'
import { renderPage } from '@/test/renderPage'
import { apiUrl, fail, ok, server } from '@/test/server'
import { ProfilePage } from './ProfilePage'

vi.mock('@/shared/i18n', async (original) => ({ ...await original<typeof import('@/shared/i18n')>(), switchLanguage: vi.fn(() => true) }))
vi.mock('@/features/auth/keycloak', () => ({ startAccountAction: vi.fn(async () => {}) }))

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
const save = () => screen.getByRole<HTMLButtonElement>('button', { name: 'Guardar cambios' })

describe('ProfilePage', () => {
  it('muestra los datos de la cuenta', async () => {
    renderPage('/profile', <ProfilePage />)
    expect(await screen.findByRole('heading', { name: 'Ana María Pérez' })).toBeTruthy()
    expect(screen.getByText('AP')).toBeTruthy()
    expect(screen.getByText('Verificado')).toBeTruthy()
    expect(screen.getByText('05/03/2026')).toBeTruthy()
    expect((await phoneInput()).value).toBe('809-555-0100')
    expect(save().disabled).toBe(true)
  })

  it('guarda el teléfono y deja el formulario sin cambios pendientes', async () => {
    renderPage('/profile', <ProfilePage />)
    const input = await phoneInput()
    await userEvent.clear(input)
    await userEvent.type(input, '829-555-0199')
    await userEvent.click(save())
    expect(await screen.findByText('Teléfono actualizado')).toBeTruthy()
    expect(bodies).toEqual([{ phone: '829-555-0199' }])
    expect(input.value).toBe('829-555-0199')
    expect(save().disabled).toBe(true)
  })

  it('vacío quita el teléfono', async () => {
    renderPage('/profile', <ProfilePage />)
    await userEvent.clear(await phoneInput())
    await userEvent.click(save())
    await waitFor(() => expect(bodies).toEqual([{ phone: null }]))
  })

  it('no envía un teléfono inválido y muestra el error de campo del backend', async () => {
    renderPage('/profile', <ProfilePage />)
    const input = await phoneInput()
    await userEvent.clear(input)
    await userEvent.type(input, '123')
    await userEvent.click(save())
    expect(await screen.findByText(/Debe ser un teléfono válido/)).toBeTruthy()
    expect(bodies).toEqual([])

    server.use(http.patch(apiUrl('/users/me'), () => fail(400, 'Error de validación', 'phone: Rechazado')))
    await userEvent.clear(input)
    await userEvent.type(input, '829-555-0199')
    await userEvent.click(save())
    expect(await screen.findByText('Rechazado')).toBeTruthy()
  })

  it('cambia la contraseña sin salir de la página', async () => {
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

  it('el selector de idioma no aparece mientras esté apagado', async () => {
    renderPage('/profile', <ProfilePage />)
    await phoneInput()
    expect(screen.queryByLabelText('Idioma')).toBeNull()
  })

  it('guarda el idioma en el usuario, sin tocar el teléfono, y lo aplica', async () => {
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    renderPage('/profile', <ProfilePage />)
    await userEvent.selectOptions(await screen.findByLabelText('Idioma'), 'English')
    await waitFor(() => expect(switchLanguage).toHaveBeenCalledWith('en-US'))
    expect(bodies).toEqual([{ locale: 'en-US' }])
  })

  it('si no se guarda el idioma lo avisa y no lo aplica', async () => {
    vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
    server.use(http.patch(apiUrl('/users/me'), () => fail(503)))
    renderPage('/profile', <ProfilePage />)
    await userEvent.selectOptions(await screen.findByLabelText('Idioma'), 'English')
    expect(await screen.findByText(/El servicio no está disponible/)).toBeTruthy()
    expect(switchLanguage).not.toHaveBeenCalled()
  })

  it('con el teléfono sin guardar pide confirmación antes de ir a Keycloak', async () => {
    renderPage('/profile', <ProfilePage />)
    await userEvent.type(await phoneInput(), '1')
    await userEvent.click(screen.getByRole('button', { name: 'Cambiar nombre' }))
    expect(startAccountAction).not.toHaveBeenCalled()
    await userEvent.click(await screen.findByRole('button', { name: 'Descartar' }))
    expect(startAccountAction).toHaveBeenCalledWith('UPDATE_PROFILE')
  })

  it('si no se puede abrir Keycloak lo avisa y permite reintentar', async () => {
    vi.mocked(startAccountAction).mockRejectedValueOnce(new Error('sin red'))
    renderPage('/profile', <ProfilePage />)
    const button = await screen.findByRole<HTMLButtonElement>('button', { name: 'Cambiar nombre' })
    await userEvent.click(button)
    expect(await screen.findByText(/No fue posible conectar/)).toBeTruthy()
    expect(button.disabled).toBe(false)
  })

  it('muestra una sola vez el resultado al volver de Keycloak', async () => {
    recordAccountAction('success', 'UPDATE_PROFILE')
    const { unmount } = renderPage('/profile', <ProfilePage />)
    expect(await screen.findByText('Tu nombre se actualizó.')).toBeTruthy()
    unmount()
    renderPage('/profile', <ProfilePage />)
    await phoneInput()
    expect(screen.queryByText('Tu nombre se actualizó.')).toBeNull()
  })

  it('con error al cargar permite reintentar', async () => {
    server.use(http.get(apiUrl('/users/me'), () => fail(503), { once: true }))
    renderPage('/profile', <ProfilePage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Reintentar' }))
    expect(await phoneInput()).toBeTruthy()
  })
})
