// @vitest-environment jsdom
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { afterAll, afterEach, beforeAll, expect, it } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { mockActorBackend, renderAt } from '@/test/renderTeam'
import type { CompanyModuleBody } from '@/types/company'
import { ModulesTab } from './ModulesTab'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { cleanup(); server.resetHandlers() })
afterAll(() => server.close())

const createModule = (module: CompanyModuleBody['module'], changes: Partial<CompanyModuleBody> = {}): CompanyModuleBody =>
  ({ module, enabled: true, locked: false, plan: 'BASIC', requirements: [], ...changes })

function mockModules(modules: CompanyModuleBody[]) {
  const sent: unknown[] = []
  let state = modules
  server.use(
    http.get(apiUrl('/companies/1/modules'), () => ok(state)),
    http.put(apiUrl('/companies/1/modules/:module'), async ({ params, request }) => {
      const { enabled } = await request.json() as { enabled: boolean }
      sent.push([params.module, enabled])
      state = state.map((body) => body.module === params.module ? { ...body, enabled } : body)
      return ok(state)
    }),
  )
  return sent
}
const MANAGER = ['COMPANY_SETTINGS_READ', 'COMPANY_SETTINGS_UPDATE']
const openTab = () => renderAt('/team/modules', '/team/modules', <ModulesTab />)
const findSwitch = (name: string) => screen.findByRole<HTMLInputElement>('switch', { name })

it('turning a module off is confirmed, and the permissions are requested again', async () => {
  const calls = mockActorBackend('OWNER', MANAGER)
  const sent = mockModules([createModule('SALES', { locked: true }), createModule('POS'), createModule('PAYROLL', { enabled: false })])
  openTab()
  await waitFor(async () => expect((await findSwitch('Punto de venta')).disabled).toBe(false))
  expect(screen.getByText('Ventas y facturación')).toBeTruthy()
  // Always on: no switch. Not built yet: not shown.
  expect(screen.getAllByRole('switch')).toHaveLength(1)

  await userEvent.click(await findSwitch('Punto de venta'))
  const dialog = await screen.findByRole('dialog')
  expect(within(dialog).getByText(/No se borra ningún dato/)).toBeTruthy()
  expect(within(dialog).queryByText(/También se desactiva/)).toBeNull()
  expect(sent).toEqual([])
  const before = calls.permissions
  await userEvent.click(within(dialog).getByRole('button', { name: 'Desactivar' }))

  expect(await screen.findByText('Módulo desactivado: Punto de venta')).toBeTruthy()
  await waitFor(async () => expect((await findSwitch('Punto de venta')).checked).toBe(false))
  await waitFor(() => expect(calls.permissions).toBeGreaterThan(before))

  await userEvent.click(await findSwitch('Punto de venta'))
  expect(await screen.findByText('Módulo activado: Punto de venta')).toBeTruthy()
  expect(sent).toEqual([['POS', false], ['POS', true]])
})

it('warns about what depends on the module', async () => {
  mockActorBackend('OWNER', MANAGER)
  mockModules([createModule('POS'), createModule('WAREHOUSES', { requirements: ['POS'] })])
  openTab()
  await waitFor(async () => expect((await findSwitch('Punto de venta')).disabled).toBe(false))
  await userEvent.click(await findSwitch('Punto de venta'))
  expect(await screen.findByText('También se desactiva lo que depende de él: Almacenes.')).toBeTruthy()
})

it('whoever only reads the settings cannot switch, and one that the plan does not include is locked', async () => {
  mockActorBackend('ACCOUNTANT', ['COMPANY_SETTINGS_READ'])
  mockModules([createModule('POS'), createModule('WAREHOUSES', { enabled: false, locked: true, plan: 'PRO' })])
  openTab()
  expect((await findSwitch('Punto de venta')).disabled).toBe(true)
  expect((await findSwitch('Almacenes')).disabled).toBe(true)
  expect(screen.getByText('Plan Pro')).toBeTruthy()
  expect(screen.getByText('No tienes permiso para activar o desactivar módulos.')).toBeTruthy()
})

it('a failure loading can be retried and an unconfirmed change says so', async () => {
  mockActorBackend('OWNER', MANAGER)
  server.use(http.get(apiUrl('/companies/1/modules'), () => fail(503)))
  openTab()
  const retry = await screen.findByRole('button', { name: 'Reintentar' })
  mockModules([createModule('POS', { enabled: false })])
  server.use(http.put(apiUrl('/companies/1/modules/POS'), () => new HttpResponse(null, { status: 504 })))
  await userEvent.click(retry)
  await waitFor(async () => expect((await findSwitch('Punto de venta')).disabled).toBe(false))
  await userEvent.click(await findSwitch('Punto de venta'))
  expect(await screen.findByText(/No pudimos confirmar el cambio/)).toBeTruthy()
})
