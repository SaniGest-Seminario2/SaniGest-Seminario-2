// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { MembersTab } from '@/components/team/MembersTab'
import { ANA, LUIS, ME, createMember, mockActorBackend, createPage, renderAt } from '@/test/renderTeam'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const OWNER_ID = '44444444-dddd-4ddd-8ddd-444444444444'
const MANAGER = ['MEMBERS_READ', 'MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE']

function mockMembers() {
  const list = [createMember(OWNER_ID, 'OWNER'), createMember(ME, 'ADMIN'), createMember(ANA, 'BILLER'), createMember(LUIS, 'CASHIER', 'SUSPENDED')]
  server.use(
    http.get(apiUrl('/companies/:id/members'), () => ok(createPage(list))),
    http.get(apiUrl('/companies/:id/members/:userId'), ({ params }) => ok(list.find((member) => member.userId === params.userId))),
  )
}

const renderPage = () => renderAt('/team/members', '/team/members', <MembersTab />)
const rowOf = async (text: RegExp) => (await screen.findByText(text)).closest('tr') as HTMLElement

async function openDetail(text: RegExp) {
  await userEvent.click(within(await rowOf(text)).getByRole('button', { name: 'Ver detalle' }))
  return screen.findByRole('dialog')
}

const footerButtons = (dialog: HTMLElement) =>
  within(dialog).getAllByRole('button').filter((element) => element.getAttribute('aria-label') !== 'Cerrar').map((element) => element.textContent)

describe('Users: table and detail', () => {
  it('columns in order, "Ver detalle" for the owner too and no pagination with one page', async () => {
    mockActorBackend('ADMIN', MANAGER)
    mockMembers()
    renderPage()
    await screen.findByText('Tú')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Usuario', 'Correo', 'Rol', 'Estado', 'Ingreso', 'Acciones'])
    expect(within(await rowOf(/Miembro · 44444444/)).getByRole('button', { name: 'Ver detalle' })).toBeTruthy()
    expect(screen.getByText('Mostrando 1–4 de 4 registros')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Anterior' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Siguiente' })).toBeNull()
  })

  it("the detail shows the policy's actions in the mockup order", async () => {
    mockActorBackend('ADMIN', MANAGER)
    mockMembers()
    renderPage()
    const dialog = await openDetail(/Miembro · 22222222/)
    expect(footerButtons(dialog)).toEqual(['Cambiar rol', 'Suspender', 'Retirar acceso', 'Cerrar'])
  })

  it('for the owner, only "Cerrar"', async () => {
    mockActorBackend('ADMIN', MANAGER)
    mockMembers()
    renderPage()
    const dialog = await openDetail(/Miembro · 44444444/)
    expect(footerButtons(dialog)).toEqual(['Cerrar'])
  })
})

describe('Invite user', () => {
  function setup(role: 'OWNER' | 'ADMIN', respond: () => Response, permissions = [...MANAGER, 'MEMBERS_INVITE']) {
    mockActorBackend(role, permissions)
    mockMembers()
    const state = { calls: 0, body: undefined as unknown }
    server.use(http.post(apiUrl('/companies/1/invitations'), async ({ request }) => {
      state.calls++
      state.body = await request.json()
      return respond()
    }))
    renderPage()
    return state
  }

  async function openInvite() {
    await userEvent.click(await screen.findByRole('button', { name: '+ Invitar usuario' }))
    return screen.getByRole('dialog', { name: 'Invitar usuario' })
  }

  async function sendInvitation(dialog: HTMLElement, email = 'nuevo@example.com') {
    await userEvent.type(within(dialog).getByLabelText(/Correo electrónico/), email)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Enviar invitación' }))
  }

  const roleOptions = (dialog: HTMLElement) =>
    within(within(dialog).getByLabelText(/Rol asignado/)).getAllByRole('option').map((option) => option.textContent)

  it('hidden without MEMBERS_INVITE', async () => {
    setup('ADMIN', () => ok({}), MANAGER)
    await screen.findByText('Tú')
    expect(screen.queryByRole('button', { name: '+ Invitar usuario' })).toBeNull()
  })

  it('roles: never Propietario; for an ADMIN, not Administrador either', async () => {
    setup('ADMIN', () => ok({}, 201))
    const dialog = await openInvite()
    expect(roleOptions(dialog)).not.toContain('Propietario')
    expect(roleOptions(dialog)).not.toContain('Administrador')
  })

  it('an OWNER can invite an Administrador, but not a Propietario', async () => {
    setup('OWNER', () => ok({}, 201))
    const dialog = await openInvite()
    expect(roleOptions(dialog)).toContain('Administrador')
    expect(roleOptions(dialog)).not.toContain('Propietario')
  })

  it('201: closes and notifies', async () => {
    const state = setup('ADMIN', () => ok({}, 201))
    await sendInvitation(await openInvite())
    expect(await screen.findByText('Invitación enviada a nuevo@example.com. Vence en 48 horas.')).toBeTruthy()
    expect(state.body).toEqual({ email: 'nuevo@example.com', role: 'BILLER' })
    expect(screen.queryByRole('dialog', { name: 'Invitar usuario' })).toBeNull()
  })

  it('400: error in the field', async () => {
    setup('ADMIN', () => fail(400, 'Error de validación', 'email: No puedes invitarte a ti mismo'))
    const dialog = await openInvite()
    await sendInvitation(dialog)
    expect(await within(dialog).findByText('No puedes invitarte a ti mismo')).toBeTruthy()
  })

  it('409: explains the conflict', async () => {
    setup('ADMIN', () => fail(409, 'Conflicto'))
    const dialog = await openInvite()
    await sendInvitation(dialog)
    expect(await within(dialog).findByText('Ya hay una invitación pendiente para ese correo o la persona ya es miembro.')).toBeTruthy()
  })

  it('504: warns and does not retry', async () => {
    const state = setup('ADMIN', () => fail(504, 'Tiempo agotado'))
    const dialog = await openInvite()
    await sendInvitation(dialog)
    expect(await within(dialog).findByText('No pudimos confirmar el envío. Revisa la pestaña Invitaciones antes de intentarlo de nuevo.')).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    await waitFor(() => expect(state.calls).toBe(1))
  })
})
