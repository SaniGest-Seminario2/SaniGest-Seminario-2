// @vitest-environment jsdom
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { renderPage } from '@/test/renderPage'
import { apiUrl, fail, ok, server } from '@/test/server'
import { ChangePasswordDialog } from './ChangePasswordDialog'

const CURRENT = 'clave-actual-123'
const NEXT = ' clave nueva 456 '
const onClose = vi.fn()
const onChanged = vi.fn()
let bodies: unknown[]

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  bodies = []
  server.use(http.post(apiUrl('/users/me/password'), async ({ request }) => {
    bodies.push(await request.json())
    return ok(null)
  }))
})
afterEach(() => {
  server.resetHandlers()
  vi.clearAllMocks()
})
afterAll(() => server.close())

const findField = (name: RegExp) => screen.findByLabelText<HTMLInputElement>(name)

async function fillAndSave(current: string, next: string, confirmation: string) {
  renderPage('/profile', <ChangePasswordDialog email="ana@example.com" onClose={onClose} onChanged={onChanged} />)
  if (current) await userEvent.type(await findField(/Contraseña actual/), current)
  if (next) await userEvent.type(await findField(/Nueva contraseña/), next)
  if (confirmation) await userEvent.type(await findField(/Confirmar contraseña/), confirmation)
  await userEvent.click(await screen.findByRole('button', { name: 'Guardar' }))
}

describe('ChangePasswordDialog', () => {
  it('sends the current and the new one without trimming spaces', async () => {
    await fillAndSave(CURRENT, NEXT, NEXT)
    await waitFor(() => expect(onChanged).toHaveBeenCalledTimes(1))
    expect(bodies).toEqual([{ currentPassword: CURRENT, newPassword: NEXT }])
  })

  it.each([
    ['too short', CURRENT, 'corta', 'corta', 'Debe tener al menos 12 caracteres'],
    ['the same as the current one', CURRENT, CURRENT, CURRENT, 'Debe ser distinta de la actual'],
    ['not matching its confirmation', CURRENT, NEXT, 'otra-cosa-distinta', 'Las contraseñas no coinciden'],
    ['missing the current one', '', NEXT, NEXT, 'Es obligatorio'],
  ])('does not send a password that is %s', async (_case, current, next, confirmation, message) => {
    await fillAndSave(current, next, confirmation)
    expect(await screen.findByText(message)).toBeTruthy()
    expect(bodies).toEqual([])
  })

  it('a wrong current password is shown in its field', async () => {
    server.use(http.post(apiUrl('/users/me/password'),
      () => fail(400, 'Error de validación', 'currentPassword: La contraseña actual no es correcta')))
    await fillAndSave(CURRENT, NEXT, NEXT)
    expect(await screen.findByText('La contraseña actual no es correcta')).toBeTruthy()
    expect((await findField(/Contraseña actual/)).getAttribute('aria-invalid')).toBe('true')
    expect(onChanged).not.toHaveBeenCalled()
  })

  it('warns about the lockout by attempts and the uncertain result', async () => {
    server.use(http.post(apiUrl('/users/me/password'), () => fail(429, 'Límite', 'Demasiados intentos fallidos.'), { once: true }))
    await fillAndSave(CURRENT, NEXT, NEXT)
    expect(await screen.findByText('Demasiados intentos fallidos.')).toBeTruthy()

    server.use(http.post(apiUrl('/users/me/password'), () => fail(504)))
    await userEvent.click(screen.getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText(/No pudimos confirmar el cambio/)).toBeTruthy()
    expect(onChanged).not.toHaveBeenCalled()
  })
})
