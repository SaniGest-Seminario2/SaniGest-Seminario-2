// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { apiUrl, fail, ok, server } from '@/test/server'
import { InvitationsTab } from './InvitationsTab'
import type { InvitationDetailBody } from '@/types/team'
import { TeamPage } from '@/pages/team/TeamPage'
import { ANA, ME, mockActorBackend, renderAt } from '@/test/renderTeam'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const FULL = ['INVITATIONS_READ', 'INVITATIONS_REVOKE', 'INVITATIONS_RESEND', 'MEMBERS_INVITE']
const isoFromNow = (offsetMs: number) => new Date(Date.now() + offsetMs).toISOString()

function createInvitation(id: string, overrides: Partial<InvitationDetailBody> = {}): InvitationDetailBody {
  return {
    id, companyId: 1, email: `${id}@example.com`, role: 'CASHIER', status: 'PENDING', invitedBy: ANA,
    createdAt: isoFromNow(-3_600_000), expiresAt: isoFromNow(86_400_000), updatedAt: isoFromNow(-3_600_000), resendCount: 0, lastSentAt: isoFromNow(-120_000),
    acceptedAt: null, acceptedBy: null, revokedAt: null, revokedBy: null, declinedAt: null, declinedBy: null, ...overrides,
  }
}

const pageOf = (items: InvitationDetailBody[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: items.length ? 1 : 0 })

function mockList(items: InvitationDetailBody[]) {
  const state = { urls: [] as URL[] }
  server.use(
    http.get(apiUrl('/companies/1/invitations'), ({ request }) => {
      state.urls.push(new URL(request.url))
      return ok(pageOf(items))
    }),
    http.get(apiUrl('/companies/1/invitations/:id'), ({ params }) => {
      const found = items.find((invitation) => invitation.id === params.id)
      return found ? ok(found) : fail(404)
    }),
  )
  return state
}

const renderTab = (path = '/team/invitations') => renderAt(path, '/team/invitations', <InvitationsTab />)
const cardOf = async (email: string) => (await screen.findByText(email)).closest('article') as HTMLElement

describe('Invitations: list and filters', () => {
  it('Pendientes by default, most recent first', async () => {
    mockActorBackend('OWNER', FULL)
    const state = mockList([createInvitation('laura')])
    renderTab()
    expect(await screen.findByText('laura@example.com')).toBeTruthy()
    expect(state.urls[0].searchParams.get('status')).toBe('PENDING')
    expect(state.urls[0].searchParams.get('sort')).toBe('createdAt,desc')
    expect((screen.getByLabelText('Estado') as HTMLSelectElement).value).toBe('PENDING')
  })

  it('each status with its badge', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([
      createInvitation('p'), createInvitation('a', { status: 'ACCEPTED', acceptedAt: isoFromNow(-1000) }),
      createInvitation('e', { status: 'EXPIRED' }), createInvitation('r', { status: 'REVOKED', revokedAt: isoFromNow(-1000) }),
      createInvitation('d', { status: 'DECLINED', declinedAt: isoFromNow(-1000) }),
    ])
    renderTab('/team/invitations?status=ALL')
    const expected: Record<string, string> = { p: 'Pendiente', a: 'Aceptada', e: 'Vencida', r: 'Revocada', d: 'Rechazada' }
    for (const [id, label] of Object.entries(expected)) {
      expect(within(await cardOf(`${id}@example.com`)).getByText(label)).toBeTruthy()
    }
  })

  it('filters go to the URL and to the query (debounced email)', async () => {
    mockActorBackend('OWNER', FULL)
    const state = mockList([createInvitation('laura')])
    const { router } = renderTab()
    await screen.findByText('laura@example.com')
    await userEvent.type(screen.getByLabelText('Buscar por correo'), 'lau')
    expect(router.state.location.search).toBe('')
    await waitFor(() => expect(router.state.location.search).toBe('?email=lau'))
    await waitFor(() => expect(state.urls.at(-1)?.searchParams.get('email')).toBe('lau'))
    expect(state.urls.filter((url) => url.searchParams.get('email') === 'l')).toHaveLength(0)

    await userEvent.selectOptions(screen.getByLabelText('Estado'), 'ACCEPTED')
    await userEvent.selectOptions(screen.getByLabelText('Rol'), 'CASHIER')
    await userEvent.selectOptions(screen.getByLabelText('Orden'), 'expiresAt,asc')
    await waitFor(() => expect(router.state.location.search).toBe('?email=lau&status=ACCEPTED&role=CASHIER&sort=expiresAt%2Casc'))
    await waitFor(() => {
      const last = state.urls.at(-1)!.searchParams
      expect([last.get('status'), last.get('role'), last.get('sort'), last.get('page')]).toEqual(['ACCEPTED', 'CASHIER', 'expiresAt,asc', '0'])
    })

    await userEvent.selectOptions(screen.getByLabelText('Estado'), 'ALL')
    await waitFor(() => expect(state.urls.at(-1)!.searchParams.get('status')).toBeNull())
  })

  it('empty state: Pendientes offers inviting; other filters, another text', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([])
    renderTab()
    expect(await screen.findByText('No hay invitaciones pendientes.')).toBeTruthy()
    expect(screen.getAllByRole('button', { name: '+ Invitar usuario' })).toHaveLength(2)
    await userEvent.selectOptions(screen.getByLabelText('Estado'), 'REVOKED')
    expect(await screen.findByText('No hay invitaciones con estos filtros.')).toBeTruthy()
  })
})

describe('Resend', () => {
  function mockResend(respond: () => Response) {
    const state = { calls: 0 }
    server.use(http.post(apiUrl('/companies/1/invitations/:id/resend'), () => { state.calls++; return respond() }))
    return state
  }

  async function confirmResend() {
    await userEvent.click(within(await cardOf('laura@example.com')).getByRole('button', { name: 'Reenviar' }))
    const dialog = screen.getByRole('dialog', { name: 'Reenviar invitación' })
    expect(within(dialog).getByText(/El enlace anterior dejará de funcionar y la invitación vencerá en 48 horas\./)).toBeTruthy()
    expect(within(dialog).getByText('Reenvíos: 2 de 5')).toBeTruthy()
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reenviar' }))
    return dialog
  }

  it('202: confirms and notifies', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura', { resendCount: 2 })])
    const state = mockResend(() => ok(createInvitation('laura'), 202))
    renderTab()
    await confirmResend()
    expect(await screen.findByText('Invitación reenviada a laura@example.com.')).toBeTruthy()
    expect(state.calls).toBe(1)
  })

  it('countdown until 60 s have passed', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura', { lastSentAt: isoFromNow(-20_000) })])
    renderTab()
    const button = within(await cardOf('laura@example.com')).getByRole('button', { name: /^Reenviar en 0:4\d$/ }) as HTMLButtonElement
    expect(button.disabled).toBe(true)
  })

  it('429 for waiting: shows the detail and refreshes', async () => {
    mockActorBackend('OWNER', FULL)
    const list = mockList([createInvitation('laura', { resendCount: 2 })])
    mockResend(() => fail(429, 'Demasiadas solicitudes', 'Debe esperar antes de volver a enviar esta invitación'))
    renderTab()
    await screen.findByText('laura@example.com')
    const before = list.urls.length
    await confirmResend()
    expect(await screen.findByText('Debe esperar antes de volver a enviar esta invitación')).toBeTruthy()
    await waitFor(() => expect(list.urls.length).toBeGreaterThan(before))
  })

  it('429 for the maximum: revokes and opens "Invitar usuario" prefilled', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura', { resendCount: 2, role: 'BILLER' })])
    const limit = 'Se alcanzó el máximo de reenvíos; revoque la invitación y cree una nueva'
    mockResend(() => HttpResponse.json({
      success: false, message: 'Demasiadas solicitudes', data: limit,
      errors: [{ field: null, code: 'resendLimit', params: {}, message: limit }],
    }, { status: 429 }))
    let revokes = 0
    server.use(http.post(apiUrl('/companies/1/invitations/laura/revoke'), () => { revokes++; return ok(createInvitation('laura', { status: 'REVOKED' })) }))
    renderTab()
    const dialog = await confirmResend()
    expect(await within(dialog).findByText('Se alcanzó el máximo de reenvíos; revoque la invitación y cree una nueva')).toBeTruthy()
    await userEvent.click(within(dialog).getByRole('button', { name: 'Revocar y crear una nueva' }))
    const invite = await screen.findByRole('dialog', { name: 'Invitar usuario' })
    expect(revokes).toBe(1)
    expect((within(invite).getByLabelText(/Correo electrónico/) as HTMLInputElement).value).toBe('laura@example.com')
    expect((within(invite).getByLabelText(/Rol asignado/) as HTMLSelectElement).value).toBe('BILLER')
  })

  it('504: warns, refreshes and does not retry', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura', { resendCount: 2 })])
    const state = mockResend(() => fail(504, 'Tiempo agotado'))
    renderTab()
    await confirmResend()
    expect(await screen.findByText('No pudimos confirmar el reenvío. Actualizamos la lista para que verifiques.')).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(state.calls).toBe(1)
  })
})

describe('Revoke', () => {
  async function openRevoke() {
    await userEvent.click(within(await cardOf('laura@example.com')).getByRole('button', { name: 'Revocar invitación' }))
    const dialog = screen.getByRole('dialog', { name: 'Revocar invitación' })
    expect(within(dialog).getByText(/¿Revocar la invitación de laura@example\.com\?/)).toBeTruthy()
    return dialog
  }

  it('200: confirms and notifies', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura')])
    let calls = 0
    server.use(http.post(apiUrl('/companies/1/invitations/laura/revoke'), () => { calls++; return ok(createInvitation('laura', { status: 'REVOKED' })) }))
    renderTab()
    const dialog = await openRevoke()
    expect(calls).toBe(0)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Revocar invitación' }))
    expect(await screen.findByText('Invitación revocada.')).toBeTruthy()
    expect(calls).toBe(1)
  })

  it('400: it can no longer be revoked', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura')])
    server.use(http.post(apiUrl('/companies/1/invitations/laura/revoke'), () => fail(400, 'Solicitud inválida')))
    renderTab()
    await userEvent.click(within(await openRevoke()).getByRole('button', { name: 'Revocar invitación' }))
    expect(await screen.findByText('La invitación ya fue aceptada o venció; no se puede revocar.')).toBeTruthy()
  })

  it('504: offers "Reintentar" and does not do it on its own', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura')])
    let calls = 0
    server.use(http.post(apiUrl('/companies/1/invitations/laura/revoke'), () => {
      calls++
      return calls === 1 ? fail(504, 'Tiempo agotado') : ok(createInvitation('laura', { status: 'REVOKED' }))
    }))
    renderTab()
    const dialog = await openRevoke()
    await userEvent.click(within(dialog).getByRole('button', { name: 'Revocar invitación' }))
    expect(await within(dialog).findByText('No pudimos confirmar la respuesta.')).toBeTruthy()
    expect(calls).toBe(1)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Invitación revocada.')).toBeTruthy()
    expect(calls).toBe(2)
  })
})

describe('Detail', () => {
  it('only the fields with a value and "Tú" in "Invitada por"', async () => {
    mockActorBackend('OWNER', FULL)
    mockList([createInvitation('laura', { invitedBy: ME, resendCount: 1 })])
    renderTab()
    await userEvent.click(within(await cardOf('laura@example.com')).getByRole('button', { name: 'Ver detalle' }))
    const dialog = await screen.findByRole('dialog', { name: 'laura@example.com' })
    await waitFor(() => expect(within(dialog).getAllByRole('term').map((dt) => dt.textContent))
      .toEqual(['Invitada por', 'Creada', 'Vence', 'Reenvíos', 'Último envío']))
    expect(within(dialog).getByText('Tú')).toBeTruthy()
    expect(within(dialog).getByText('1 de 5')).toBeTruthy()
  })
})

describe('Tab', () => {
  function renderTeam(permissions: string[]) {
    mockActorBackend('ADMIN', permissions)
    const store = makeStore()
    store.dispatch(tokenReceived('t'))
    store.dispatch(companySelected(1))
    const router = createMemoryRouter(
      [{ path: '/team', element: <TeamPage />, children: [{ path: 'members', element: null }] }],
      { initialEntries: ['/team/members'] },
    )
    render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  }

  it('does not appear without INVITATIONS_READ', async () => {
    renderTeam(['MEMBERS_READ'])
    expect(await screen.findByRole('tab', { name: 'Usuarios' })).toBeTruthy()
    expect(screen.queryByRole('tab', { name: 'Invitaciones' })).toBeNull()
  })

  it('appears with INVITATIONS_READ', async () => {
    renderTeam(['MEMBERS_READ', 'INVITATIONS_READ'])
    expect(await screen.findByRole('tab', { name: 'Invitaciones' })).toBeTruthy()
  })
})
