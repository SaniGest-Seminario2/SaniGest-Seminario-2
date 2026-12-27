// @vitest-environment jsdom
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { invoicesApi } from '@/features/invoices/api/invoicesApi'
import { addOtherOpenSession, createCashHandlers, OTHER_CASHIER, resetCashMock } from '@/mocks/cash'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { formatDateTime } from '@/shared/lib/formatDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CLOSING_TITLE, RECEIPT_TITLE } from './CashPage'
import { CONFIRM_COLLECTION } from './CollectionEditor'
import { EXCESS_OVER_CASH } from './model/cashMath'
import { CASHIER_FILTER } from './CashSessionsPage'
import { CASH_REFUNDS_TITLE, CASH_SALES_TITLE, CashDocuments } from './CashDocuments'
import { GO_TO_CASH } from './CashSessionDetailPage'
import type { CashSessionDetail } from './model/types'
import {
  ALREADY_OPEN, ALREADY_PAID, COUNT_FIRST, COUNT_LABEL, EXPIRED_NOTICE, EXTEND_LABEL, INVOICE_CHANGED, MOCK_BADGE, NO_COLLECTIONS, OPEN_FIRST,
  OPENING_PROMPT, SESSION_CHANGED, SESSION_EXPIRED, SESSION_NOT_FOUND, SESSION_NOT_OPEN, UNCERTAIN,
} from './model/texts'
import { CLOSE_TITLE, CONFIRM_CLOSE, OPEN_TITLE } from './SessionDialog'

/** Caja sobre las rutas reales, con el menú y el mock autónomo de caja (hora fija: 08:03 en Santo Domingo). */

const NOW = new Date('2026-12-23T12:03:00Z')
const CARMEN = 'Carmen Báez 3'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  // Solo la fecha: los temporizadores siguen siendo los reales.
  vi.useFakeTimers({ toFake: ['Date'], now: NOW })
  vi.stubEnv('VITE_FEATURE_CASH', 'true')
  vi.stubEnv('VITE_MOCK_CASH', 'false')
  vi.spyOn(window, 'alert').mockImplementation(() => undefined)
  vi.spyOn(window, 'confirm').mockImplementation(() => true)
})
afterEach(() => {
  // Ningún diálogo nativo en ningún flujo.
  expect(window.alert).not.toHaveBeenCalled()
  expect(window.confirm).not.toHaveBeenCalled()
  vi.useRealTimers()
  server.resetHandlers()
  resetCashMock()
  resetMovementsMock()
  resetReceivablesMock()
  resetCustomersMock()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

const CASHIER = ['PAYMENTS_READ', 'PAYMENTS_CREATE', 'RECEIVABLES_READ', 'INVOICES_READ', 'CUSTOMERS_READ']
const ACCOUNTANT = ['PAYMENTS_READ', 'RECEIVABLES_READ', 'RECEIVABLES_MANAGE', 'INVOICES_READ', 'CASH_SESSIONS_READ']
const VIEWER = ['PAYMENTS_READ', 'RECEIVABLES_READ', 'INVOICES_READ']
const OWNER = [...new Set([...CASHIER, ...ACCOUNTANT])]

function setup(entry = '/cash', permissions = CASHIER, overrides: Parameters<typeof server.use> = []) {
  server.use(
    ...overrides,
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'CASHIER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    ...createCashHandlers({ latencyMs: 0, readAll: permissions.includes('CASH_SESSIONS_READ') }),
    ...createReceivablesHandlers({ latencyMs: 0, now: () => NOW }),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, store, user: userEvent.setup() }
}

/** Otra pestaña del mismo usuario: la API directa, con su token. */
async function direct(method: 'GET' | 'POST', path: string, body?: unknown) {
  const headers: Record<string, string> = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  if (method === 'POST') headers['Idempotency-Key'] = crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  return (await response.json() as { data: Record<string, unknown> }).data
}
/** FAC-900012 en el mock de cuentas por cobrar. */
const FAC_900012 = '00000000-0000-4000-d000-000100000011'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const status = () => screen.getByText(/^Caja (abierta|cerrada)/, { selector: 'p' })
const row = async (invoice: string) => (await screen.findByText(invoice)).closest('tr') as HTMLElement
const indicator = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const total = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const confirm = () => screen.getByRole('button', { name: CONFIRM_COLLECTION })

async function openCash(user: ReturnType<typeof userEvent.setup>, amount = '2000') {
  await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
  await user.click(screen.getByRole('button', { name: 'Abrir caja' }))
  const dialog = screen.getByRole('dialog', { name: OPEN_TITLE })
  expect(within(dialog).getByText(OPENING_PROMPT)).toBeTruthy()
  await user.type(within(dialog).getByLabelText(/^Efectivo/), amount)
  await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
  await waitFor(() => expect(status().textContent).toMatch(/^Caja abierta/))
}

/** FAC-900012 del mock de cuentas por cobrar: RD$ 2,950.00 pendientes. */
async function startCollection(user: ReturnType<typeof userEvent.setup>, invoice = 'FAC-900012') {
  await user.click(within(await row(invoice)).getByRole('button', { name: 'Cobrar' }))
  const editor = await screen.findByRole('dialog', { name: 'Registrar cobro' })
  await within(editor).findByRole('option', { name: 'Caja general' })
  await chooseCash(user, editor, 0)
  return editor
}
const ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
/** Con dos cajas no se propone ninguna: se elige la del medio `index`. */
const chooseCash = (user: ReturnType<typeof userEvent.setup>, editor: HTMLElement, index: number) =>
  user.selectOptions(within(editor).getAllByLabelText(/^Cuenta/)[index], ACCOUNT)

describe('pantalla de caja', () => {
  it('encabezado, estado, indicadores, tabla de la maqueta y "Cobrar" deshabilitado con la caja cerrada', async () => {
    setup()
    expect(await screen.findByRole('heading', { level: 1, name: 'Caja y cobros' })).toBeTruthy()
    expect(screen.getByText('Consulta facturas y prepara cobros de clientes.')).toBeTruthy()
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    expect(status().getAttribute('role')).toBe('status')
    const link = screen.getByRole('link', { name: 'Caja y cobros' })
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
    expect(status().textContent).toBe(`Caja abierta · CAJ-000003 desde el ${formatDateTime(NOW)} · Fondo RD$ 2,000.00 · Vence hoy a las 4:03 p. m.`)
    expect(screen.getByRole('button', { name: 'Arqueo y cierre' })).toBeTruthy()
    expect(await screen.findByText(NO_COLLECTIONS)).toBeTruthy()

    const editor = await startCollection(user)
    expect(within(editor).getByText(`FAC-900012 · ${CARMEN} · Saldo: RD$ 2,950.00`)).toBeTruthy()
    expect((confirm() as HTMLButtonElement).disabled).toBe(true)
    // Excedente sin efectivo: error en vivo y botón deshabilitado.
    await user.selectOptions(within(editor).getByLabelText(/^Método\*?$/), 'CARD')
    expect(within(within(editor).getByLabelText(/^Método\*?$/)).getAllByRole('option').map((o) => o.textContent)).toEqual(['Efectivo', 'Tarjeta', 'Transferencia', 'Cheque'])
    // La única cuenta de tarjetas se propone sola.
    await waitFor(() => expect((within(editor).getByLabelText(/^Cuenta/) as HTMLSelectElement).value).toBe(accountIdOf(1, 'CARDS_RECEIVABLE')))
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '3000')
    expect(within(editor).getByText(`${EXCESS_OVER_CASH}.`)).toBeTruthy()
    expect((confirm() as HTMLButtonElement).disabled).toBe(true)
    // Tarjeta 2,000 + efectivo 1,000: cambio 50.
    await user.clear(within(editor).getByLabelText(/^Monto recibido/))
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '2000')
    await user.click(within(editor).getByRole('button', { name: '+ Agregar medio' }))
    await user.type(within(editor).getAllByLabelText(/^Monto recibido/)[1], '1000.00')
    // Falta la cuenta del segundo medio.
    expect((confirm() as HTMLButtonElement).disabled).toBe(true)
    expect(within(editor).getByText('Es obligatorio')).toBeTruthy()
    await chooseCash(user, editor, 1)
    expect([total('Recibido'), total('Aplicado'), total('Cambio'), total('Nuevo saldo')])
      .toEqual(['RD$ 3,000.00', 'RD$ 2,950.00', 'RD$ 50.00', 'RD$ 0.00'])
    expect(within(editor).queryByText(`${EXCESS_OVER_CASH}.`)).toBeNull()
    await user.click(confirm())

    const receipt = await screen.findByRole('article', { name: RECEIPT_TITLE })
    for (const text of ['RCJ-000002', 'FAC-900012', CARMEN, 'RD$ 50.00']) expect(within(receipt).getByText(text)).toBeTruthy()
    // Un cobro de factura REC- por medio, leído del historial de la cuenta por cobrar (invalidada tras el cobro).
    const lines = within(within(receipt).getByRole('list', { name: 'Medios del cobro' })).getAllByRole('listitem')
    await waitFor(() => expect(lines.map((l) => l.textContent)).toEqual([
      expect.stringMatching(/^Tarjeta: RD\$ 2,000\.00 · Cobro REC-\d{6}$/), expect.stringMatching(/^Efectivo: RD\$ 1,000\.00 · Cobro REC-\d{6}$/),
    ]))
    await user.click(within(receipt).getByRole('button', { name: 'Imprimir recibo' }))
    expect(print).toHaveBeenCalled()
    const history = await screen.findByRole('list', { name: 'Cobros del turno' })
    expect(within(history).getByText('RCJ-000002')).toBeTruthy()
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
    for (const text of ['CAJ-000003', 'RD$ 2,950.00', 'RD$ 2,900.00', 'RD$ -50.00']) expect(within(result).getByText(text)).toBeTruthy()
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

  it('"Cobrar" abre un modal: foco en el primer campo, Escape lo cierra sin cobrar y el foco vuelve al botón', async () => {
    const { user } = setup()
    await openCash(user)
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    const button = within(await row('FAC-900012')).getByRole('button', { name: 'Cobrar' })
    expect(document.activeElement).toBe(button)
    // Al volver a abrirlo empieza de cero.
    await user.click(button)
    const again = await screen.findByRole('dialog', { name: 'Registrar cobro' })
    const method = await within(again).findByLabelText(/^Método/)
    expect(document.activeElement).toBe(method)
    expect((within(again).getByLabelText(/^Monto recibido/) as HTMLInputElement).value).toBe('')
    expect(screen.getByText(NO_COLLECTIONS)).toBeTruthy()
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

/** Pasa el tiempo y vuelve a la pestaña, que es cuando la página mira la hora sin esperar a su temporizador. */
function advanceTo(iso: string) {
  vi.setSystemTime(new Date(iso))
  act(() => { document.dispatchEvent(new Event('visibilitychange')) })
}

describe('duración del turno', () => {
  it('al abrir: control deslizante y casilla sincronizados, hora de vencimiento y rango de 1 a 12', async () => {
    const { user } = setup()
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    await user.click(screen.getByRole('button', { name: 'Abrir caja' }))
    const dialog = screen.getByRole('dialog', { name: OPEN_TITLE })
    const slider = within(dialog).getByRole('slider') as HTMLInputElement
    const box = within(dialog).getByRole('spinbutton') as HTMLInputElement
    expect([slider.value, box.value]).toEqual(['8', '8'])
    expect(within(dialog).getByText('Vence hoy a las 4:03 p. m.')).toBeTruthy()
    fireEvent.change(slider, { target: { value: '5' } })
    expect(box.value).toBe('5')
    expect(within(dialog).getByText('Vence hoy a la 1:03 p. m.')).toBeTruthy()
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '100')
    await user.clear(box)
    await user.type(box, '13')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    expect(within(dialog).getByText('Debe estar entre 1 y 12 horas')).toBeTruthy()
    await user.clear(box)
    await user.type(box, '2')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await waitFor(() => expect(status().textContent).toMatch(/Vence hoy a las 10:03 a\. m\.$/))
  })

  it('avisa 15 minutos antes y permite extender', async () => {
    const { user } = setup()
    await openCash(user)
    advanceTo('2026-12-23T19:40:00Z')
    expect(screen.queryByRole('button', { name: EXTEND_LABEL })).toBeNull()
    advanceTo('2026-12-23T19:50:00Z')
    await user.click(await screen.findByRole('button', { name: EXTEND_LABEL }))
    const dialog = screen.getByRole('dialog', { name: EXTEND_LABEL })
    // No puede vencer a más de 12 horas de ahora: 11 enteras.
    expect((within(dialog).getByRole('slider') as HTMLInputElement).max).toBe('11')
    fireEvent.change(within(dialog).getByRole('slider'), { target: { value: '2' } })
    expect(within(dialog).getByText('Vence hoy a las 6:03 p. m.')).toBeTruthy()
    await user.click(within(dialog).getByRole('button', { name: 'Extender' }))
    expect(await screen.findByText('Turno extendido: vence hoy a las 6:03 p. m.')).toBeTruthy()
    await waitFor(() => expect(status().textContent).toMatch(/Vence hoy a las 6:03 p\. m\.$/))
    expect(screen.queryByRole('button', { name: EXTEND_LABEL })).toBeNull()
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('al vencer: no se cobra, y tras el arqueo se puede abrir otro', async () => {
    const { user } = setup()
    await openCash(user)
    advanceTo('2026-12-24T14:00:00Z')
    expect(await screen.findByText(EXPIRED_NOTICE)).toBeTruthy()
    expect(screen.getByText(/^Turno vencido, pendiente de arqueo · CAJ-000003 .* · Venció ayer a las 4:03 p\. m\.$/)).toBeTruthy()
    const cobrar = within(await row('FAC-900001')).getByRole('button', { name: 'Cobrar' }) as HTMLButtonElement
    expect([cobrar.disabled, cobrar.title]).toEqual([true, COUNT_FIRST])
    await user.click(screen.getByRole('button', { name: COUNT_LABEL }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '2000')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    await screen.findByRole('article', { name: CLOSING_TITLE })
    await openCash(user)
  })

  it('si vence con el cobro a medias: el servidor lo rechaza y se explica', async () => {
    const { user } = setup()
    await openCash(user)
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    vi.setSystemTime(new Date('2026-12-23T20:03:00Z'))
    await user.click(confirm())
    expect(await screen.findByText(SESSION_EXPIRED)).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.getByText(EXPIRED_NOTICE)).toBeTruthy()
  })

  it.each([
    ['vencido', new Date(NOW.getTime() - 60_000), true], ['sin vencimiento', null, true], ['vigente', new Date(NOW.getTime() + 60_000), false],
  ])('OWNER ante el turno ajeno %s', async (_name, expiresAt, allowed) => {
    const id = addOtherOpenSession(1, new Date(NOW.getTime() - 9 * 3_600_000), expiresAt)
    const { user } = setup(`/cash/sessions/${id}`, OWNER)
    await screen.findByText(`Cajero: ${OTHER_CASHIER}`)
    if (!allowed) {
      await new Promise((resolve) => setTimeout(resolve, 200))
      expect(screen.queryByRole('button', { name: COUNT_LABEL })).toBeNull()
      return
    }
    await user.click(await screen.findByRole('button', { name: COUNT_LABEL }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '1000')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    expect((await screen.findByText('Cerrado por')).nextElementSibling?.textContent).toBe('Usuario de prueba')
    expect(screen.queryByRole('button', { name: COUNT_LABEL })).toBeNull()
  })

  it('ACCOUNTANT ve "Vencido" en el historial, pero no puede hacer el arqueo', async () => {
    const id = addOtherOpenSession(1, new Date(NOW.getTime() - 9 * 3_600_000), new Date(NOW.getTime() - 60_000))
    const { router } = setup('/cash/sessions', ACCOUNTANT)
    expect(await screen.findByText('Vencido')).toBeTruthy()
    await act(() => router.navigate(`/cash/sessions/${id}`))
    await screen.findByText(`Cajero: ${OTHER_CASHIER}`)
    expect(screen.queryByRole('button', { name: COUNT_LABEL })).toBeNull()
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
    expect(screen.getByRole('link', { name: 'Caja y cobros' }).getAttribute('href')).toBe('/cash/sessions')
    expect(screen.queryByText('Solo tus turnos')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Abrir caja' })).toBeNull()
  })

  it('ACCOUNTANT en /cash: va al historial, sin abrir ni cobrar', async () => {
    const { router } = setup('/cash', ACCOUNTANT)
    await waitFor(() => expect(router.state.location.pathname).toBe('/cash/sessions'))
    expect(await screen.findByText('CAJ-000001')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Abrir caja' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Cobrar' })).toBeNull()
  })

  it('CASHIER: sin filtro "Cajero"; solo ve sus turnos', async () => {
    setup('/cash/sessions')
    expect(await screen.findByText('CAJ-000001')).toBeTruthy()
    expect(screen.queryByLabelText(CASHIER_FILTER)).toBeNull()
    expect(screen.queryByText(OTHER_CASHIER)).toBeNull()
  })

  it('ACCOUNTANT: filtra por cajero y abre el detalle de un turno ajeno sin acciones', async () => {
    const { user } = setup('/cash/sessions', ACCOUNTANT)
    expect(await screen.findByRole('cell', { name: OTHER_CASHIER })).toBeTruthy()
    const filter = await screen.findByLabelText(CASHIER_FILTER)
    await waitFor(() => expect(within(filter).getAllByRole('option').map((o) => o.textContent)).toEqual(['Todos', OTHER_CASHIER, 'Usuario de prueba']))
    await user.selectOptions(filter, within(filter).getByRole('option', { name: OTHER_CASHIER }))
    await waitFor(() => expect(screen.queryByText('CAJ-000001')).toBeNull())
    await user.click(screen.getByRole('link', { name: 'CAJ-000002' }))
    expect(await screen.findByRole('heading', { level: 1, name: 'Turno CAJ-000002' })).toBeTruthy()
    expect(screen.getByText(`Cajero: ${OTHER_CASHIER}`)).toBeTruthy()
    for (const action of [GO_TO_CASH, 'Cobrar', 'Arqueo y cierre', 'Abrir caja']) expect(screen.queryByRole('button', { name: action })).toBeNull()
    expect(screen.queryByRole('link', { name: GO_TO_CASH })).toBeNull()
  })

  it('OWNER: opera la caja y ve los turnos de todos con el filtro de cajero', async () => {
    const { user } = setup('/cash', OWNER)
    expect((await screen.findByRole('link', { name: 'Caja y cobros' })).getAttribute('href')).toBe('/cash')
    await openCash(user)
    await user.click(screen.getByRole('link', { name: 'Ver turnos' }))
    expect(await screen.findByRole('cell', { name: OTHER_CASHIER })).toBeTruthy()
    expect(screen.getByLabelText(CASHIER_FILTER)).toBeTruthy()
    // Su turno abierto: el detalle lleva a la caja.
    await user.click(screen.getByRole('link', { name: 'CAJ-000003' }))
    expect(await screen.findByRole('link', { name: GO_TO_CASH })).toBeTruthy()
  })

  it('detalle: un turno ajeno (404) o inexistente es "Turno no encontrado"', async () => {
    setup(`/cash/sessions/${crypto.randomUUID()}`)
    expect(await screen.findByRole('heading', { level: 1, name: SESSION_NOT_FOUND })).toBeTruthy()
  })

  it('VIEWER: no ve el módulo', async () => {
    setup('/cash/sessions', VIEWER)
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Caja y cobros' })).toBeNull()
  })

  it('con el flag apagado: "Página no encontrada"', async () => {
    vi.stubEnv('VITE_FEATURE_CASH', 'false')
    setup('/cash')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
  })
})

describe('contrato con el backend', () => {
  it('GET /current: el 404 es la caja cerrada, sin error ni aviso', async () => {
    setup()
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    await row('FAC-900001')
    expect(screen.queryByRole('alert')).toBeNull()
    expect(screen.queryByText(/no tienes un turno/i)).toBeNull()
    expect((screen.getByRole('button', { name: 'Abrir caja' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it.each([403, 503])('GET /current: un %i se muestra como error', async (code) => {
    setup('/cash', CASHIER, [http.get(apiUrl('/companies/1/cash-sessions/current'), () => fail(code))])
    expect(await screen.findByRole('button', { name: 'Reintentar' })).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Abrir caja' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('cuerpos exactos con null e Idempotency-Key en abrir, cobrar y cerrar', async () => {
    const seen: { path: string; key: string | null; body: unknown }[] = []
    const capture = ({ request }: { request: Request }) => {
      void request.clone().json().then((body) => seen.push({ path: new URL(request.url).pathname, key: request.headers.get('Idempotency-Key'), body }))
      return undefined
    }
    const { user } = setup()
    server.use(
      http.post(apiUrl('/companies/1/cash-sessions'), capture),
      http.post(apiUrl('/companies/1/cash-sessions/:id/collections'), capture),
      http.post(apiUrl('/companies/1/cash-sessions/:id/close'), capture),
    )
    await openCash(user, '500')
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '1000')
    await user.click(within(editor).getByRole('button', { name: '+ Agregar medio' }))
    await user.selectOptions(within(editor).getAllByLabelText(/^Método\*?$/)[1], 'CARD')
    await user.type(within(editor).getAllByLabelText(/^Monto recibido/)[1], '500')
    await user.click(confirm())
    await screen.findByRole('article', { name: RECEIPT_TITLE })
    await user.click(screen.getByRole('button', { name: 'Arqueo y cierre' }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '1500')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    await screen.findByRole('article', { name: CLOSING_TITLE })

    await waitFor(() => expect(seen).toHaveLength(3))
    expect(seen.every((s) => UUID.test(s.key ?? ''))).toBe(true)
    expect(new Set(seen.map((s) => s.key)).size).toBe(3)
    expect(seen[0].body).toStrictEqual({ openingFloat: '500.00', durationHours: 8 })
    expect(seen[1].body).toStrictEqual({
      invoiceId: FAC_900012, invoiceVersion: expect.any(Number), tenders: [
        { method: 'CASH', account: ACCOUNT, amount: '1000.00' }, { method: 'CARD', account: accountIdOf(1, 'CARDS_RECEIVABLE'), amount: '500.00' },
      ],
      notes: null, sessionVersion: 0,
    })
    expect(seen[2].body).toStrictEqual({ countedCash: '1500.00', notes: null, version: 1 })
  })

  it('cobro: actualiza la caché de la factura con la respuesta e invalida facturas y cuentas por cobrar', async () => {
    let invoiceReads = 0
    const { user, store } = setup()
    server.use(http.get(apiUrl('/companies/1/invoices/:id'), () => {
      invoiceReads++
      return ok({ id: FAC_900012, number: 'FAC-900012', balance: invoiceReads === 1 ? '2950.00' : '0.00', paymentStatus: invoiceReads === 1 ? 'PENDING' : 'PAID', version: 9 })
    }))
    const sub = store.dispatch(invoicesApi.endpoints.getInvoice.initiate({ companyId: 1, id: FAC_900012 }))
    await waitFor(() => expect(invoiceReads).toBe(1))
    await openCash(user)
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '2950')
    await user.click(confirm())
    await screen.findByRole('article', { name: RECEIPT_TITLE })
    const cached = () => invoicesApi.endpoints.getInvoice.select({ companyId: 1, id: FAC_900012 })(store.getState()).data
    // La respuesta se aplica antes de la relectura, y la relectura llega (Invoice invalidado).
    await waitFor(() => expect(cached()).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' }))
    await waitFor(() => expect(invoiceReads).toBe(2))
    // Cuentas por cobrar (listado de pendientes): la factura saldada desaparece.
    await waitFor(() => expect(within(screen.getByRole('table')).queryByText('FAC-900012')).toBeNull())
    sub.unsubscribe()
  })

  it('409 al abrir: ya hay un turno abierto en otra pestaña → se muestra ese turno', async () => {
    const { user } = setup()
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    await direct('POST', '/cash-sessions', { openingFloat: '750.00', durationHours: 10 })
    await user.click(screen.getByRole('button', { name: 'Abrir caja' }))
    const dialog = screen.getByRole('dialog', { name: OPEN_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '500')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await waitFor(() => expect(status().textContent).toBe(`Caja abierta · CAJ-000003 desde el ${formatDateTime(NOW)} · Fondo RD$ 750.00 · Vence hoy a las 6:03 p. m.`))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(await screen.findByText(ALREADY_OPEN)).toBeTruthy()
  })

  it('409 al cobrar con el turno cerrado en otra pestaña → "Caja cerrada" con aviso', async () => {
    const { user } = setup()
    await openCash(user, '0')
    const editor = await startCollection(user)
    const current = await direct('GET', '/cash-sessions/current') as { id: string; version: number }
    await direct('POST', `/cash-sessions/${current.id}/close`, { countedCash: '0.00', notes: null, version: current.version })
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(confirm())
    await waitFor(() => expect(status().textContent).toBe('Caja cerrada'))
    expect(await screen.findByText(SESSION_NOT_OPEN)).toBeTruthy()
    expect(screen.queryByRole('dialog', { name: 'Registrar cobro' })).toBeNull()
  })

  it('409 al cobrar una factura saldada en otra pestaña → se cierra el editor con "Esta factura ya fue saldada"', async () => {
    const { user } = setup()
    await openCash(user)
    const editor = await startCollection(user)
    const receivable = await direct('GET', `/receivables/${FAC_900012}`) as { invoiceVersion: number }
    await direct('POST', `/invoices/${FAC_900012}/payments`, {
      amount: '2950.00', paymentDate: '2026-12-23', method: 'CASH', account: ACCOUNT, reference: null, notes: null, invoiceVersion: receivable.invoiceVersion,
    })
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(confirm())
    expect(await screen.findByText(ALREADY_PAID)).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Registrar cobro' })).toBeNull())
    expect(status().textContent).toMatch(/^Caja abierta/)
  })

  it('409 al cobrar con la factura cambiada → el editor sigue con el saldo y la versión nuevos', async () => {
    const keys: string[] = []
    const bodies: { invoiceVersion: number }[] = []
    const { user } = setup()
    server.use(http.post(apiUrl('/companies/1/cash-sessions/:id/collections'), async ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key') ?? '')
      bodies.push(await request.clone().json() as { invoiceVersion: number })
      return undefined
    }))
    await openCash(user)
    const editor = await startCollection(user)
    const receivable = await direct('GET', `/receivables/${FAC_900012}`) as { invoiceVersion: number }
    await direct('POST', `/invoices/${FAC_900012}/payments`, {
      amount: '950.00', paymentDate: '2026-12-23', method: 'CASH', account: ACCOUNT, reference: null, notes: null, invoiceVersion: receivable.invoiceVersion,
    })
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(confirm())
    expect(await within(editor).findByText(INVOICE_CHANGED)).toBeTruthy()
    expect(await within(editor).findByText(`FAC-900012 · ${CARMEN} · Saldo: RD$ 2,000.00`)).toBeTruthy()
    await waitFor(() => expect((confirm() as HTMLButtonElement).disabled).toBe(false))
    await user.click(confirm())
    expect(await screen.findByRole('article', { name: RECEIPT_TITLE })).toBeTruthy()
    expect(keys[1]).not.toBe(keys[0])
    expect(bodies[1].invoiceVersion).toBe(bodies[0].invoiceVersion + 1)
  })
})

describe('ventas y devoluciones de contado', () => {
  it('lista las que cambiaron el efectivo del turno y nada si no hay', () => {
    const session = { sales: [{ number: 'FAC-000009', customerName: 'Ana', amount: '590.00' }], refunds: [] } as unknown as CashSessionDetail
    render(<CashDocuments session={session} />)
    expect(screen.getByRole('list', { name: CASH_SALES_TITLE }).textContent).toBe('FAC-000009AnaRD$ 590.00')
    expect(screen.queryByText(CASH_REFUNDS_TITLE)).toBeNull()
  })
})
