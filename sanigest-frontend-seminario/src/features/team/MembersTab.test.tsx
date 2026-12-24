// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { MembersTab } from './MembersTab'
import { ANA, LUIS, ME, member, page, renderAt, mockActorBackend } from './support/renderTeam'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const MANAGER_PERMISSIONS = ['MEMBERS_READ', 'MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE']

function useMembers(handler?: (url: URL) => void) {
  const state = { list: [member(ME, 'ADMIN'), member(ANA, 'BILLER'), member(LUIS, 'CASHIER', 'SUSPENDED')], gets: 0 }
  server.use(http.get(apiUrl('/companies/:id/members'), ({ request }) => {
    state.gets++
    handler?.(new URL(request.url))
    return ok(page(state.list))
  }), http.get(apiUrl('/companies/:id/members/:userId'), ({ params }) => {
    const found = state.list.find((m) => m.userId === params.userId)
    return found ? ok(found) : fail(404)
  }))
  return state
}

function renderMembers(path = '/team/members') {
  return renderAt(path, '/team/members', <MembersTab />)
}

const rowOf = async (text: RegExp) => (await screen.findByText(text)).closest('tr') as HTMLElement

/** Abre "Ver detalle" de la fila y devuelve el diálogo. */
async function openDetail(text: RegExp) {
  await userEvent.click(within(await rowOf(text)).getByRole('button', { name: 'Ver detalle' }))
  return screen.findByRole('dialog')
}

/** Las acciones viven en el detalle (como en la maqueta). */
async function openAction(text: RegExp, action: string) {
  const detail = await openDetail(text)
  await userEvent.click(within(detail).getByRole('button', { name: action }))
}

describe('MembersTab', () => {
  it('lista con "Tú" y guarda filtros y página en la URL', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const urls: URL[] = []
    useMembers((url) => urls.push(url))
    const { router } = renderMembers('/team/members?page=2')
    expect(await screen.findByText('Tú')).toBeTruthy()
    expect(screen.getByText('Miembro · 22222222').closest('[title]')?.getAttribute('title')).toContain(ANA)
    expect(urls[0].searchParams.get('page')).toBe('2')
    expect(urls[0].searchParams.get('size')).toBe('20')

    await userEvent.selectOptions(screen.getByLabelText('Estado'), 'SUSPENDED')
    await waitFor(() => expect(router.state.location.search).toBe('?status=SUSPENDED'))
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('status')).toBe('SUSPENDED'))
    expect(urls.at(-1)?.searchParams.get('page')).toBe('0')

    await userEvent.selectOptions(screen.getByLabelText('Rol'), 'CASHIER')
    await waitFor(() => expect(router.state.location.search).toBe('?status=SUSPENDED&role=CASHIER'))
  })

  it('muestra nombre, correo, rol, estado e ingreso que envía el backend', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const state = useMembers()
    state.list[1] = { ...member(ANA, 'BILLER'), firstName: 'Ana', lastName: 'Martínez', email: 'ana@pyme.do' }
    renderMembers()
    const row = await rowOf(/^Ana Martínez$/)
    expect(within(row).getByText('ana@pyme.do')).toBeTruthy()
    // Sin perfil (servicio de usuarios caído) la fila se muestra igual, con "—" en el correo.
    expect(within(await rowOf(/Miembro · /)).getByText('—')).toBeTruthy()
  })

  it('busca usuarios con debounce, guarda `q` en la URL y vuelve a la primera página', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const urls: URL[] = []
    useMembers((url) => urls.push(url))
    const { router } = renderMembers('/team/members?page=3')
    await screen.findByText('Tú')

    await userEvent.type(screen.getByRole('searchbox', { name: 'Buscar usuario' }), '  ana ')
    await waitFor(() => expect(router.state.location.search).toBe('?q=ana'))
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('q')).toBe('ana'))
    expect(urls.at(-1)?.searchParams.get('page')).toBe('0')
    // Una sola consulta con el texto final, no una por tecla.
    expect(urls.filter((u) => u.searchParams.has('q'))).toHaveLength(1)

    await userEvent.clear(screen.getByRole('searchbox', { name: 'Buscar usuario' }))
    await waitFor(() => expect(router.state.location.search).toBe(''))
    await waitFor(() => expect(urls.at(-1)?.searchParams.has('q')).toBe(false))
  })

  it('lee `q` de la URL al cargar', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const urls: URL[] = []
    useMembers((url) => urls.push(url))
    renderMembers('/team/members?q=luis')
    await screen.findByText('Tú')
    expect(urls[0].searchParams.get('q')).toBe('luis')
    expect((screen.getByRole('searchbox', { name: 'Buscar usuario' }) as HTMLInputElement).value).toBe('luis')
  })

  it('ignora filtros inválidos de la URL', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const urls: URL[] = []
    useMembers((url) => urls.push(url))
    renderMembers('/team/members?status=FOO&role=OWNERX&page=-3')
    await screen.findByText('Tú')
    expect(urls[0].searchParams.get('status')).toBeNull()
    expect(urls[0].searchParams.get('role')).toBeNull()
    expect(urls[0].searchParams.get('page')).toBe('0')
  })

  it('cambia el rol y avisa "Rol actualizado"', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const state = useMembers()
    let body: unknown
    server.use(http.patch(apiUrl('/companies/1/members/:userId/role'), async ({ request, params }) => {
      body = await request.json()
      state.list = state.list.map((m) => (m.userId === params.userId ? { ...m, role: 'VIEWER' } : m))
      return ok(member(ANA, 'VIEWER'))
    }))
    renderMembers()
    // Un ADMIN no puede asignar ADMIN ni administrarse a sí mismo.
    const self = await openDetail(/^Tú$/)
    expect(within(self).queryByRole('button', { name: 'Cambiar rol' })).toBeNull()
    await userEvent.click(within(self).getByText('Cerrar', { selector: 'button' }))
    await openAction(/Miembro · 22222222/, 'Cambiar rol')
    const dialog = screen.getByRole('dialog', { name: 'Cambiar rol' })
    expect(within(dialog).queryByRole('option', { name: 'Administrador' })).toBeNull()
    await userEvent.selectOptions(within(dialog).getByLabelText(/^Nuevo rol/), 'VIEWER')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText('Rol actualizado')).toBeTruthy()
    expect(body).toEqual({ role: 'VIEWER' })
    await waitFor(async () => expect(within(await rowOf(/Miembro · 22222222/)).getByText('Consulta')).toBeTruthy())
  })

  it('suspende solo tras confirmar', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    useMembers()
    let calls = 0
    server.use(http.post(apiUrl('/companies/1/members/:userId/suspend'), () => {
      calls++
      return ok(member(ANA, 'BILLER', 'SUSPENDED'))
    }))
    renderMembers()
    await openAction(/Miembro · 22222222/, 'Suspender')
    const dialog = screen.getByRole('dialog', { name: 'Suspender miembro' })
    expect(calls).toBe(0)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Suspender' }))
    expect(await screen.findByText('Miembro suspendido')).toBeTruthy()
    expect(calls).toBe(1)
  })

  it('409: explica el conflicto y recarga la lista', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const state = useMembers()
    server.use(http.post(apiUrl('/companies/1/members/:userId/reactivate'), () => fail(409, 'Conflicto')))
    renderMembers()
    await openAction(/Miembro · 33333333/, 'Reactivar')
    const before = state.gets
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reactivar' }))
    expect(await screen.findByText('Otro usuario modificó este miembro al mismo tiempo. Actualizamos la lista; inténtalo de nuevo.')).toBeTruthy()
    await waitFor(() => expect(state.gets).toBeGreaterThan(before))
  })

  it('504: una sola llamada, sin reintento, y recarga para verificar', async () => {
    mockActorBackend('ADMIN', MANAGER_PERMISSIONS)
    const state = useMembers()
    let calls = 0
    server.use(http.delete(apiUrl('/companies/1/members/:userId'), () => {
      calls++
      return fail(504, 'Tiempo agotado')
    }))
    renderMembers()
    await openAction(/Miembro · 22222222/, 'Retirar acceso')
    const dialog = screen.getByRole('dialog', { name: 'Retirar acceso' })
    expect(within(dialog).getByText(/Para que vuelva, tendrás que invitarlo de nuevo\./)).toBeTruthy()
    const before = state.gets
    await userEvent.click(within(dialog).getByRole('button', { name: 'Retirar acceso' }))
    expect(await screen.findByText('No pudimos confirmar el cambio. Actualizamos la lista para que verifiques.')).toBeTruthy()
    await waitFor(() => expect(state.gets).toBeGreaterThan(before))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(calls).toBe(1)
  })
})
