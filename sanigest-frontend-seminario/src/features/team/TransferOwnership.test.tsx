// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { useActivePermissions } from '@/features/company/usePermission'
import { TransferOwnershipSection } from './components/TransferOwnershipSection'
import { ANA, LUIS, ME, member, page, renderAt, mockActorBackend } from './support/renderTeam'

/** Suscribe los permisos como lo hace el AppLayout, para observar su invalidación. */
function PermissionsProbe() {
  useActivePermissions()
  return null
}

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

function setup(transfer: () => Response | Promise<Response>) {
  const calls = mockActorBackend('OWNER', ['COMPANY_READ', 'COMPANY_OWNERSHIP_TRANSFER', 'MEMBERS_READ'])
  const state = { transfers: 0, body: undefined as unknown }
  server.use(
    http.get(apiUrl('/companies/:id/members'), () => ok(page([member(ME, 'OWNER'), member(ANA, 'ADMIN'), member(LUIS, 'VIEWER')]))),
    http.post(apiUrl('/companies/1/transfer-ownership'), async ({ request }) => {
      state.transfers++
      state.body = await request.json()
      return transfer()
    }),
  )
  renderAt('/team/company', '/team/company', <><PermissionsProbe /><TransferOwnershipSection companyId={1} companyName="Ferretería Sol" /></>)
  return { calls, state }
}

async function openDialog() {
  await userEvent.selectOptions(await screen.findByLabelText(/^Nuevo propietario/), ANA)
  await userEvent.click(screen.getByRole('button', { name: 'Transferir propiedad' }))
  return screen.getByRole('dialog', { name: 'Transferir propiedad' })
}

describe('Transferir propiedad', () => {
  it('no ofrece al propio actor como candidato', async () => {
    setup(() => ok({}))
    const select = await screen.findByLabelText(/^Nuevo propietario/)
    expect(within(select).queryByRole('option', { name: 'Tú' })).toBeNull()
  })

  it('exige escribir el nombre de la empresa; al transferir recarga los permisos', async () => {
    const { calls, state } = setup(() => ok({ companyId: 1, previousOwner: member(ME, 'ADMIN'), newOwner: member(ANA, 'OWNER') }))
    const dialog = await openDialog()
    expect(within(dialog).getByText(/Esta acción no se puede deshacer por tu cuenta\./)).toBeTruthy()
    const confirm = within(dialog).getByRole('button', { name: 'Transferir propiedad' }) as HTMLButtonElement
    expect(confirm.disabled).toBe(true)
    await userEvent.type(within(dialog).getByLabelText(/^Escribe «Ferretería Sol» para confirmar/), 'Ferretería Sol')
    await waitFor(() => expect(calls.permissions).toBeGreaterThan(0))
    const permissionCallsBefore = calls.permissions
    await userEvent.click(confirm)
    expect(await screen.findByText('Propiedad transferida')).toBeTruthy()
    expect(state.body).toEqual({ newOwnerUserId: ANA })
    await waitFor(() => expect(calls.permissions).toBeGreaterThan(permissionCallsBefore))
  })

  it('400: muestra el detalle del backend', async () => {
    const { state } = setup(() => fail(400, 'Error de validación', 'newOwnerUserId: debe ser un UUID'))
    const dialog = await openDialog()
    await userEvent.type(within(dialog).getByLabelText(/^Escribe «Ferretería Sol» para confirmar/), 'Ferretería Sol')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Transferir propiedad' }))
    expect(await within(dialog).findByText(/newOwnerUserId: debe ser un UUID/)).toBeTruthy()
    expect(state.transfers).toBe(1)
  })
})
