// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createCashHandlers, resetCashMock } from '@/mocks/cash'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CLOSING_TITLE, RECEIPT_TITLE } from './CashPage'
import { CONFIRM_COLLECTION } from './CollectionEditor'
import { EXCESS_OVER_CASH } from './model/cashMath'
import { INVOICE_CHANGED, MOCK_BADGE, NO_COLLECTIONS, OPEN_FIRST, SESSION_CHANGED, UNCERTAIN } from './model/texts'
import { CLOSE_TITLE, CONFIRM_CLOSE, OPEN_TITLE } from './SessionDialog'

/** Caja sobre las rutas reales, con el menú y el mock autónomo de caja (hora fija: 08:03 en Santo Domingo). */

const NOW = new Date('2026-12-23T12:03:00Z')
const CARMEN = 'Carmen Báez 3'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_CASH', 'true')
  vi.stubEnv('VITE_MOCK_CASH', 'false')
  vi.spyOn(window, 'alert').mockImplementation(() => undefined)
  vi.spyOn(window, 'confirm').mockImplementation(() => true)
})
afterEach(() => {
  // Ningún diálogo nativo en ningún flujo.
  expect(window.alert).not.toHaveBeenCalled()
  expect(window.confirm).not.toHaveBeenCalled()
  server.resetHandlers()
  resetCashMock()
  resetReceivablesMock()
  resetCustomersMock()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

const CASHIER = ['PAYMENTS_READ', 'PAYMENTS_CREATE', 'RECEIVABLES_READ', 'INVOICES_READ', 'CUSTOMERS_READ']
const ACCOUNTANT = ['PAYMENTS_READ', 'RECEIVABLES_READ', 'RECEIVABLES_MANAGE', 'INVOICES_READ', 'FINANCE_READ', 'FINANCE_MANAGE']
const VIEWER = ['PAYMENTS_READ', 'RECEIVABLES_READ', 'INVOICES_READ', 'FINANCE_READ']

function setup(entry = '/cash', permissions = CASHIER) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'CASHIER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    ...createCashHandlers({ latencyMs: 0, now: () => NOW }),
    ...createReceivablesHandlers({ latencyMs: 0, now: () => NOW }),
    ...createCustomersHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, user: userEvent.setup() }
}

const status = () => screen.getByText(/^Caja (abierta|cerrada)/, { selector: 'p' })
const row = async (invoice: string) => (await screen.findByText(invoice)).closest('tr') as HTMLElement
const indicator = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const total = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const confirm = () => screen.getByRole('button', { name: CONFIRM_COLLECTION })

async function openCash(user: ReturnType<typeof userEvent.setup>, amount = '2000') {
  await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
  await user.click(screen.getByRole('button', { name: 'Abrir caja' }))
  const dialog = screen.getByRole('dialog', { name: OPEN_TITLE })
  expect(within(dialog).getByText('Introduce el fondo inicial del turno.')).toBeTruthy()
  await user.type(within(dialog).getByLabelText(/^Efectivo/), amount)
  await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
  await waitFor(() => expect(status().textContent).toMatch(/^Caja abierta/))
}

/** FAC-900012 del mock de cuentas por cobrar: RD$ 2,950.00 pendientes. */
async function startCollection(user: ReturnType<typeof userEvent.setup>, invoice = 'FAC-900012') {
  await user.click(within(await row(invoice)).getByRole('button', { name: 'Cobrar' }))
  const editor = await screen.findByRole('article', { name: 'Registrar cobro' })
  await within(editor).findByLabelText(/^Monto recibido/)
  return editor
}

describe('pantalla de caja', () => {
  it('encabezado, estado, indicadores, tabla de la maqueta y "Cobrar" deshabilitado con la caja cerrada', async () => {
    setup()
    expect(await screen.findByRole('heading', { level: 1, name: 'Caja y cobros' })).toBeTruthy()
    expect(screen.getByText('Consulta facturas y prepara cobros de clientes.')).toBeTruthy()
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    expect(status().getAttribute('role')).toBe('status')
    const link = screen.getByRole('link', { name: 'Caja' })
    expect(link.getAttribute('href')).toBe('/cash')
    expect(screen.getByPlaceholderText('Buscar factura o cliente')).toBeTruthy()
    const r = await row('FAC-900001')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(['Factura', 'Cliente', 'Total', 'Saldo pendiente', 'Acción'])
    const cobrar = within(r).getByRole('button', { name: 'Cobrar' }) as HTMLButtonElement
    expect(cobrar.disabled).toBe(true)
    expect(cobrar.title).toBe(OPEN_FIRST)
    await waitFor(() => expect(indicator('Facturas pendientes')).toBe('13'))
    expect(indicator('Cobros del turno')).toBe('RD$ 0.00')
    for (const demo of [/modo demostración/i, /Simular cobro/, /Recibo de demostración/, /Simulación temporal/]) expect(screen.queryByText(demo)).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('búsqueda con debounce', async () => {
    const { user, router } = setup()
    await row('FAC-900001')
    await user.type(screen.getByPlaceholderText('Buscar factura o cliente'), 'Báez')
    await waitFor(() => expect(new URLSearchParams(router.state.location.search).get('q')).toBe('Báez'))
    await waitFor(() => expect(screen.queryByText('FAC-900001')).toBeNull())
    expect(screen.getByText('FAC-900012')).toBeTruthy()
  })

  it('flujo completo: abrir → cobrar con varios medios y cambio → recibo → historial → arqueo y cierre', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => undefined)
    const { user } = setup()
    await openCash(user)
    expect(status().textContent).toBe('Caja abierta · CAJ-000002 desde 08:03 · Fondo RD$ 2,000.00')
    expect(screen.getByRole('button', { name: 'Arqueo y cierre' })).toBeTruthy()
    expect(await screen.findByText(NO_COLLECTIONS)).toBeTruthy()

    const editor = await startCollection(user)
    expect(within(editor).getByText(`FAC-900012 · ${CARMEN} · Saldo: RD$ 2,950.00`)).toBeTruthy()
    expect((confirm() as HTMLButtonElement).disabled).toBe(true)
    // Excedente sin efectivo: error en vivo y botón deshabilitado.
    await user.selectOptions(within(editor).getByLabelText('Método'), 'CARD')
    expect(within(editor).getAllByRole('option').map((o) => o.textContent)).toEqual(['Efectivo', 'Tarjeta', 'Transferencia', 'Cheque'])
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '3000')
    expect(within(editor).getByText(`${EXCESS_OVER_CASH}.`)).toBeTruthy()
    expect((confirm() as HTMLButtonElement).disabled).toBe(true)
    // Tarjeta 2,000 + efectivo 1,000: cambio 50.
    await user.clear(within(editor).getByLabelText(/^Monto recibido/))
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '2000')
    await user.click(within(editor).getByRole('button', { name: '+ Agregar medio' }))
    await user.type(within(editor).getAllByLabelText(/^Monto recibido/)[1], '1000.00')
    expect([total('Recibido'), total('Aplicado'), total('Cambio'), total('Nuevo saldo')])
      .toEqual(['RD$ 3,000.00', 'RD$ 2,950.00', 'RD$ 50.00', 'RD$ 0.00'])
    expect(within(editor).queryByText(`${EXCESS_OVER_CASH}.`)).toBeNull()
    await user.click(confirm())

    const receipt = await screen.findByRole('article', { name: RECEIPT_TITLE })
    for (const text of ['REC-000002', 'FAC-900012', CARMEN, 'Tarjeta: RD$ 2,000.00 · Efectivo: RD$ 1,000.00', 'RD$ 50.00']) {
      expect(within(receipt).getByText(text)).toBeTruthy()
    }
    await user.click(within(receipt).getByRole('button', { name: 'Imprimir recibo' }))
    expect(print).toHaveBeenCalled()
    const history = await screen.findByRole('list', { name: 'Cobros del turno' })
    expect(within(history).getByText('REC-000002')).toBeTruthy()
    expect(within(history).getByText('Tarjeta, Efectivo')).toBeTruthy()
    await waitFor(() => expect(indicator('Cobros del turno')).toBe('RD$ 2,950.00'))
    expect(indicator('Efectivo neto')).toBe('RD$ 950.00')
    expect(indicator('Otros medios')).toBe('RD$ 2,000.00')
    await waitFor(() => expect(within(screen.getByRole('table')).queryByText('FAC-900012')).toBeNull())
    await waitFor(() => expect(indicator('Facturas pendientes')).toBe('12'))

    // Arqueo: esperado 2,950.00; faltan 50.00 → notas obligatorias.
    await user.click(screen.getByRole('button', { name: 'Arqueo y cierre' }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    expect(within(dialog).getByText('Efectivo esperado: RD$ 2,950.00. Introduce el efectivo contado.')).toBeTruthy()
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '2900')
    const difference = within(dialog).getByText(/^Diferencia:/)
    expect(difference.textContent).toBe('Diferencia: RD$ -50.00')
    expect(difference.className).toMatch(/short/)
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    expect(within(dialog).getByText('Explica la diferencia del arqueo')).toBeTruthy()
    await user.type(within(dialog).getByLabelText(/^Notas del arqueo/), 'Cambio mal entregado')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))

    const result = await screen.findByRole('article', { name: CLOSING_TITLE })
    for (const text of ['CAJ-000002', 'RD$ 2,950.00', 'RD$ 2,900.00', 'RD$ -50.00']) expect(within(result).getByText(text)).toBeTruthy()
    expect(within(result).getByRole('button', { name: 'Imprimir cierre' })).toBeTruthy()
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('diferencia cero en verde y sin notas obligatorias', async () => {
    const { user } = setup()
    await openCash(user, '500')
    await user.click(screen.getByRole('button', { name: 'Arqueo y cierre' }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '500')
    expect(within(dialog).getByText(/^Diferencia:/).className).toMatch(/even/)
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    expect(await screen.findByRole('article', { name: CLOSING_TITLE })).toBeTruthy()
  })

  it('cobro 409: aviso, relectura y clave nueva; 504: reintento con la misma clave', async () => {
    const { user } = setup()
    await openCash(user)
    const keys: string[] = []
    let mode: 'conflict' | 'timeout' | 'pass' = 'conflict'
    server.use(http.post(apiUrl('/companies/1/cash-sessions/:id/collections'), ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key') ?? '')
      if (mode === 'conflict') { mode = 'timeout'; return fail(409) }
      if (mode === 'timeout') { mode = 'pass'; return fail(504) }
      return undefined
    }))
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(confirm())
    expect(await within(editor).findByText(INVOICE_CHANGED)).toBeTruthy()
    await waitFor(() => expect((confirm() as HTMLButtonElement).disabled).toBe(false))
    await user.click(confirm())
    expect(await within(editor).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(editor).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByRole('article', { name: RECEIPT_TITLE })).toBeTruthy()
    expect(keys).toHaveLength(3)
    expect(keys[1]).not.toBe(keys[0])
    expect(keys[2]).toBe(keys[1])
  })

  it('cierre 409: aviso y relectura; 504: reintento con la misma clave', async () => {
    const { user } = setup()
    await openCash(user, '0')
    const keys: string[] = []
    let mode: 'conflict' | 'timeout' | 'pass' = 'conflict'
    server.use(http.post(apiUrl('/companies/1/cash-sessions/:id/close'), ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key') ?? '')
      if (mode === 'conflict') { mode = 'timeout'; return fail(409) }
      if (mode === 'timeout') { mode = 'pass'; return fail(504) }
      return undefined
    }))
    await user.click(screen.getByRole('button', { name: 'Arqueo y cierre' }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '0')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    expect(await within(dialog).findByText(SESSION_CHANGED)).toBeTruthy()
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    expect(await within(dialog).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(dialog).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByRole('article', { name: CLOSING_TITLE })).toBeTruthy()
    expect(keys).toHaveLength(3)
    expect(keys[1]).not.toBe(keys[0])
    expect(keys[2]).toBe(keys[1])
  })

  it('con el mock activo: "Datos de prueba"; las facturas son las de cuentas por cobrar, con enlace a su ficha', async () => {
    vi.stubEnv('VITE_MOCK_CASH', 'true')
    vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
    setup()
    expect(await screen.findByText(MOCK_BADGE)).toBeTruthy()
    const number = await screen.findByRole('link', { name: 'FAC-900001' })
    expect(number.getAttribute('href')).toBe('/receivables/00000000-0000-4000-d000-000100000000')
  })
})

describe('historial de turnos y permisos', () => {
  it('CASHIER: ve sus turnos, con el cerrado previo y su diferencia negativa', async () => {
    setup('/cash/sessions')
    const r = (await screen.findByText('CAJ-000001')).closest('tr') as HTMLElement
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Turno', 'Cajero', 'Apertura', 'Cierre', 'Fondo', 'Esperado', 'Contado', 'Diferencia', 'Estado'])
    expect(within(r).getByText('RD$ -150.00').className).toMatch(/short/)
    expect(within(r).getByText('Cerrado')).toBeTruthy()
    expect(screen.getByText('Solo tus turnos')).toBeTruthy()
    expect(screen.getByLabelText('Estado')).toBeTruthy()
  })

  it('ACCOUNTANT: el menú lleva al historial, que ve; no abre caja', async () => {
    setup('/cash/sessions', ACCOUNTANT)
    expect(await screen.findByText('CAJ-000001')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Caja' }).getAttribute('href')).toBe('/cash/sessions')
    expect(screen.queryByText('Solo tus turnos')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Abrir caja' })).toBeNull()
  })

  it('ACCOUNTANT en /cash: sin acceso', async () => {
    setup('/cash', ACCOUNTANT)
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })

  it('VIEWER: no ve el módulo', async () => {
    setup('/cash/sessions', VIEWER)
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Caja' })).toBeNull()
  })

  it('con el flag apagado: "Página no encontrada"', async () => {
    vi.stubEnv('VITE_FEATURE_CASH', 'false')
    setup('/cash')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
  })
})
