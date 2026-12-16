// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { MembersTab } from './MembersTab'
import { ANA, LUIS, ME, member, mockActorBackend, page, renderAt } from './support/renderTeam'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const OWNER_ID = '44444444-dddd-4ddd-8ddd-444444444444'
const MANAGER = ['MEMBERS_READ', 'MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE']

function mockMembers() {
  const list = [member(OWNER_ID, 'OWNER'), member(ME, 'ADMIN'), member(ANA, 'BILLER'), member(LUIS, 'CASHIER', 'SUSPENDED')]
  server.use(
    http.get(apiUrl('/companies/:id/members'), () => ok(page(list))),
    http.get(apiUrl('/companies/:id/members/:userId'), ({ params }) => ok(list.find((m) => m.userId === params.userId))),
  )
}

const render = () => renderAt('/team/members', '/team/members', <MembersTab />)
const rowOf = async (text: RegExp) => (await screen.findByText(text)).closest('tr') as HTMLElement

async function openDetail(text: RegExp) {
  await userEvent.click(within(await rowOf(text)).getByRole('button', { name: 'Ver detalle' }))
  return screen.findByRole('dialog')
}

const footerButtons = (dialog: HTMLElement) =>
  within(dialog).getAllByRole('button').filter((b) => b.getAttribute('aria-label') !== 'Cerrar').map((b) => b.textContent)

describe('Usuarios: tabla y detalle', () => {
  it('columnas en orden, "Ver detalle" también para el propietario y sin paginación con una página', async () => {
    mockActorBackend('ADMIN', MANAGER)
    mockMembers()
    render()
    await screen.findByText('Tú')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Usuario', 'Correo', 'Rol', 'Estado', 'Ingreso', 'Acciones'])
    expect(within(await rowOf(/Miembro · 44444444/)).getByRole('button', { name: 'Ver detalle' })).toBeTruthy()
    expect(screen.getByText('Mostrando 1–4 de 4 registros')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Anterior' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Siguiente' })).toBeNull()
  })

  it('el detalle muestra las acciones de la política en el orden de la maqueta', async () => {
    mockActorBackend('ADMIN', MANAGER)
    mockMembers()
    render()
    const dialog = await openDetail(/Miembro · 22222222/)
    expect(footerButtons(dialog)).toEqual(['Cambiar rol', 'Suspender', 'Retirar acceso', 'Cerrar'])
  })

  it('para el propietario, solo "Cerrar"', async () => {
    mockActorBackend('ADMIN', MANAGER)
    mockMembers()
    render()
    const dialog = await openDetail(/Miembro · 44444444/)
    expect(footerButtons(dialog)).toEqual(['Cerrar'])
  })
})

describe('Invitar usuario', () => {
  function setup(role: 'OWNER' | 'ADMIN', respond: () => Response, permissions = [...MANAGER, 'MEMBERS_INVITE']) {
    mockActorBackend(role, permissions)
    mockMembers()
    const state = { calls: 0, body: undefined as unknown }
    server.use(http.post(apiUrl('/companies/1/invitations'), async ({ request }) => {
      state.calls++
      state.body = await request.json()
      return respond()
    }))
    render()
    return state
  }

  async function openInvite() {
    await userEvent.click(await screen.findByRole('button', { name: '+ Invitar usuario' }))
    return screen.getByRole('dialog', { name: 'Invitar usuario' })
  }

  async function send(dialog: HTMLElement, email = 'nuevo@example.com') {
    await userEvent.type(within(dialog).getByLabelText(/Correo electrónico/), email)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Enviar invitación' }))
  }

  const roleOptions = (dialog: HTMLElement) =>
    within(within(dialog).getByLabelText(/Rol asignado/)).getAllByRole('option').map((o) => o.textContent)

  it('oculto sin MEMBERS_INVITE', async () => {
    setup('ADMIN', () => ok({}), MANAGER)
    await screen.findByText('Tú')
    expect(screen.queryByRole('button', { name: '+ Invitar usuario' })).toBeNull()
  })

  it('roles: nunca Propietario; un ADMIN tampoco Administrador', async () => {
    setup('ADMIN', () => ok({}, 201))
    const dialog = await openInvite()
    expect(roleOptions(dialog)).not.toContain('Propietario')
    expect(roleOptions(dialog)).not.toContain('Administrador')
  })

  it('un OWNER puede invitar Administrador, pero no Propietario', async () => {
    setup('OWNER', () => ok({}, 201))
    const dialog = await openInvite()
    expect(roleOptions(dialog)).toContain('Administrador')
    expect(roleOptions(dialog)).not.toContain('Propietario')
  })

  it('201: cierra y avisa', async () => {
    const state = setup('ADMIN', () => ok({}, 201))
    await send(await openInvite())
    expect(await screen.findByText('Invitación enviada a nuevo@example.com. Vence en 48 horas.')).toBeTruthy()
    expect(state.body).toEqual({ email: 'nuevo@example.com', role: 'BILLER' })
    expect(screen.queryByRole('dialog', { name: 'Invitar usuario' })).toBeNull()
  })

  it('400: error en el campo', async () => {
    setup('ADMIN', () => fail(400, 'Error de validación', 'email: No puedes invitarte a ti mismo'))
    const dialog = await openInvite()
    await send(dialog)
    expect(await within(dialog).findByText('No puedes invitarte a ti mismo')).toBeTruthy()
  })

  it('409: explica el conflicto', async () => {
    setup('ADMIN', () => fail(409, 'Conflicto'))
    const dialog = await openInvite()
    await send(dialog)
    expect(await within(dialog).findByText('Ya hay una invitación pendiente para ese correo o la persona ya es miembro.')).toBeTruthy()
  })

  it('504: avisa y no reintenta', async () => {
    const state = setup('ADMIN', () => fail(504, 'Tiempo agotado'))
    const dialog = await openInvite()
    await send(dialog)
    expect(await within(dialog).findByText('No pudimos confirmar el envío. Revisa la pestaña Invitaciones antes de intentarlo de nuevo.')).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    await waitFor(() => expect(state.calls).toBe(1))
  })
})
