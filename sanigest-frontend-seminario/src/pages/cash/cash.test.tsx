// @vitest-environment jsdom
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { invoicesApi } from '@/apis/invoices/invoicesApi'
import { addOtherOpenSession, createCashHandlers, OTHER_CASHIER, resetCashMock } from '@/mocks/cash'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { formatDateTime } from '@/shared/lib/formatDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { EXCESS_OVER_CASH } from '@/services/cash/cashMath'
import { CashDocuments } from '@/components/cash/CashDocuments'
import type { CashSessionDetail } from '@/types/cash'
import {
  ALREADY_OPEN, ALREADY_PAID, COUNT_FIRST, COUNT_LABEL, EXPIRED_NOTICE, EXTEND_LABEL, INVOICE_CHANGED, MOCK_BADGE, NO_COLLECTIONS, OPEN_FIRST,
  CASH_REFUNDS_TITLE, CASH_SALES_TITLE, CASHIER_FILTER, CLOSE_TITLE, CLOSING_TITLE, CONFIRM_CLOSE, CONFIRM_COLLECTION, GO_TO_CASH, OPEN_TITLE,
  OPENING_PROMPT, RECEIPT_TITLE, SESSION_CHANGED, SESSION_EXPIRED, SESSION_NOT_FOUND, SESSION_NOT_OPEN, UNCERTAIN,
} from '@/constants/cash'

/** Cash register on the real routes, with the menu and the standalone cash register mock (fixed time: 08:03 in Santo Domingo). */

const NOW = new Date('2026-12-23T12:03:00Z')
const CARMEN = 'Carmen Báez 3'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  // Only the date: the timers are still the real ones.
  vi.useFakeTimers({ toFake: ['Date'], now: NOW })
  vi.stubEnv('VITE_FEATURE_CASH', 'true')
  vi.stubEnv('VITE_MOCK_CASH', 'false')
  vi.spyOn(window, 'alert').mockImplementation(() => undefined)
  vi.spyOn(window, 'confirm').mockImplementation(() => true)
})
afterEach(() => {
  // No native dialog in any flow.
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

/** The invoices these tests collect are the last ones to expire: page 2 of the list. */
const SECOND_PAGE = '/cash?page=1'

function setup(entry = SECOND_PAGE, permissions = CASHIER, overrides: Parameters<typeof server.use> = []) {
  server.use(
    ...overrides,
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'CASHIER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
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

/** Another tab of the same user: the API directly, with their token. */
async function callDirectly(method: 'GET' | 'POST', path: string, body?: unknown) {
  const headers: Record<string, string> = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  if (method === 'POST') headers['Idempotency-Key'] = crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  return (await response.json() as { data: Record<string, unknown> }).data
}
/** FAC-900012 in the accounts receivable mock. */
const FAC_900012 = '00000000-0000-4000-d000-000100000011'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const getStatus = () => screen.getByText(/^Caja (abierta|cerrada)/, { selector: 'p' })
const findRow = async (invoice: string) => (await screen.findByText(invoice)).closest('tr') as HTMLElement
const indicatorValue = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const readTotal = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const getConfirm = () => screen.getByRole('button', { name: CONFIRM_COLLECTION })

async function openCash(user: ReturnType<typeof userEvent.setup>, amount = '2000') {
  await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
  await user.click(screen.getByRole('button', { name: 'Abrir caja' }))
  const dialog = screen.getByRole('dialog', { name: OPEN_TITLE })
  expect(within(dialog).getByText(OPENING_PROMPT)).toBeTruthy()
  await user.type(within(dialog).getByLabelText(/^Efectivo/), amount)
  await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
  await waitFor(() => expect(getStatus().textContent).toMatch(/^Caja abierta/))
}

/** FAC-900012 of the accounts receivable mock: RD$ 2,950.00 outstanding. */
async function startCollection(user: ReturnType<typeof userEvent.setup>, invoice = 'FAC-900012') {
  await user.click(within(await findRow(invoice)).getByRole('button', { name: 'Cobrar' }))
  const editor = await screen.findByRole('dialog', { name: 'Registrar cobro' })
  await within(editor).findByRole('option', { name: 'Caja general' })
  await chooseCash(user, editor, 0)
  return editor
}
const ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
/** With two cash accounts none is suggested: the one of the payment method at `index` is chosen. */
const chooseCash = (user: ReturnType<typeof userEvent.setup>, editor: HTMLElement, index: number) =>
  user.selectOptions(within(editor).getAllByLabelText(/^Cuenta/)[index], ACCOUNT)

describe('cash register screen', () => {
  it('header, status, indicators, mockup table and "Cobrar" disabled with the register closed', async () => {
    setup()
    expect(await screen.findByRole('heading', { level: 1, name: 'Caja' })).toBeTruthy()
    expect(screen.getByText('Abre tu turno, cobra en el mostrador y cuadra el efectivo.')).toBeTruthy()
    await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
    expect(getStatus().getAttribute('role')).toBe('status')
    const link = screen.getByRole('link', { name: 'Caja' })
    expect(link.getAttribute('href')).toBe('/cash')
    expect(screen.getByPlaceholderText('Buscar factura o cliente')).toBeTruthy()
    const element = await findRow('FAC-900001')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(['Factura', 'Cliente', 'Total', 'Saldo pendiente', 'Acción'])
    const collectButton = within(element).getByRole('button', { name: 'Cobrar' }) as HTMLButtonElement
    expect(collectButton.disabled).toBe(true)
    expect(collectButton.title).toBe(OPEN_FIRST)
    await waitFor(() => expect(indicatorValue('Facturas pendientes')).toBe('13'))
    expect(indicatorValue('Cobros del turno')).toBe('RD$ 0.00')
    for (const demo of [/modo demostración/i, /Simular cobro/, /Recibo de demostración/, /Simulación temporal/]) expect(screen.queryByText(demo)).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('debounced search', async () => {
    const { user, router } = setup()
    await findRow('FAC-900001')
    await user.type(screen.getByPlaceholderText('Buscar factura o cliente'), 'Báez')
    await waitFor(() => expect(new URLSearchParams(router.state.location.search).get('q')).toBe('Báez'))
    await waitFor(() => expect(screen.queryByText('FAC-900001')).toBeNull())
    expect(screen.getByText('FAC-900012')).toBeTruthy()
  })

  it('full flow: open → collect with several payment methods and change → receipt → history → cash count and close', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => undefined)
    const { user } = setup()
    await openCash(user)
    expect(getStatus().textContent).toBe(`Caja abierta · CAJ-000003 desde el ${formatDateTime(NOW)} · Fondo RD$ 2,000.00 · Vence hoy a las 4:03 p. m.`)
    expect(screen.getByRole('button', { name: 'Arqueo y cierre' })).toBeTruthy()
    expect(await screen.findByText(NO_COLLECTIONS)).toBeTruthy()

    const editor = await startCollection(user)
    expect(within(editor).getByText(`FAC-900012 · ${CARMEN} · Saldo: RD$ 2,950.00`)).toBeTruthy()
    expect((getConfirm() as HTMLButtonElement).disabled).toBe(true)
    // Excess without cash: live error and disabled button.
    await user.selectOptions(within(editor).getByLabelText(/^Método\*?$/), 'CARD')
    expect(within(within(editor).getByLabelText(/^Método\*?$/)).getAllByRole('option').map((option) => option.textContent)).toEqual(['Efectivo', 'Tarjeta', 'Transferencia', 'Cheque'])
    // The only card account is suggested on its own.
    await waitFor(() => expect((within(editor).getByLabelText(/^Cuenta/) as HTMLSelectElement).value).toBe(accountIdOf(1, 'CARDS_RECEIVABLE')))
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '3000')
    expect(within(editor).getByText(`${EXCESS_OVER_CASH}.`)).toBeTruthy()
    expect((getConfirm() as HTMLButtonElement).disabled).toBe(true)
    // Card 2,000 + cash 1,000: change 50.
    await user.clear(within(editor).getByLabelText(/^Monto recibido/))
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '2000')
    await user.click(within(editor).getByRole('button', { name: '+ Agregar medio' }))
    await user.type(within(editor).getAllByLabelText(/^Monto recibido/)[1], '1000.00')
    // The second payment method's account is missing.
    expect((getConfirm() as HTMLButtonElement).disabled).toBe(true)
    expect(within(editor).getByText('Es obligatorio')).toBeTruthy()
    await chooseCash(user, editor, 1)
    expect([readTotal('Recibido'), readTotal('Aplicado'), readTotal('Cambio'), readTotal('Nuevo saldo')])
      .toEqual(['RD$ 3,000.00', 'RD$ 2,950.00', 'RD$ 50.00', 'RD$ 0.00'])
    expect(within(editor).queryByText(`${EXCESS_OVER_CASH}.`)).toBeNull()
    await user.click(getConfirm())

    const receipt = await screen.findByRole('article', { name: RECEIPT_TITLE })
    for (const text of ['RCJ-000002', 'FAC-900012', CARMEN, 'RD$ 50.00']) expect(within(receipt).getByText(text)).toBeTruthy()
    // One REC- invoice payment per payment method, read from the receivable's history (invalidated after the collection).
    const lines = within(within(receipt).getByRole('list', { name: 'Medios del cobro' })).getAllByRole('listitem')
    await waitFor(() => expect(lines.map((line) => line.textContent)).toEqual([
      expect.stringMatching(/^Tarjeta: RD\$ 2,000\.00 · Cobro REC-\d{6}$/), expect.stringMatching(/^Efectivo: RD\$ 1,000\.00 · Cobro REC-\d{6}$/),
    ]))
    await user.click(within(receipt).getByRole('button', { name: 'Imprimir recibo' }))
    expect(print).toHaveBeenCalled()
    const history = await screen.findByRole('list', { name: 'Cobros del turno' })
    expect(within(history).getByText('RCJ-000002')).toBeTruthy()
    expect(within(history).getByText('Tarjeta, Efectivo')).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Cobros del turno')).toBe('RD$ 2,950.00'))
    expect(indicatorValue('Efectivo neto')).toBe('RD$ 950.00')
    expect(indicatorValue('Otros medios')).toBe('RD$ 2,000.00')
    await waitFor(() => expect(within(screen.getByRole('table')).queryByText('FAC-900012')).toBeNull())
    await waitFor(() => expect(indicatorValue('Facturas pendientes')).toBe('12'))

    // Count: expected 2,950.00; 50.00 missing → notes required.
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
    await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('zero difference in green and without required notes', async () => {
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

  it('collection 409: notice, refetch and new key; 504: retry with the same key', async () => {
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
    await user.click(getConfirm())
    expect(await within(editor).findByText(INVOICE_CHANGED)).toBeTruthy()
    await waitFor(() => expect((getConfirm() as HTMLButtonElement).disabled).toBe(false))
    await user.click(getConfirm())
    expect(await within(editor).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(editor).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByRole('article', { name: RECEIPT_TITLE })).toBeTruthy()
    expect(keys).toHaveLength(3)
    expect(keys[1]).not.toBe(keys[0])
    expect(keys[2]).toBe(keys[1])
  })

  it('"Cobrar" opens a modal: focus on the first field, Escape closes it without collecting and the focus returns to the button', async () => {
    const { user } = setup()
    await openCash(user)
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    const button = within(await findRow('FAC-900012')).getByRole('button', { name: 'Cobrar' })
    expect(document.activeElement).toBe(button)
    // When it is opened again it starts from scratch.
    await user.click(button)
    const again = await screen.findByRole('dialog', { name: 'Registrar cobro' })
    const method = await within(again).findByLabelText(/^Método/)
    expect(document.activeElement).toBe(method)
    expect((within(again).getByLabelText(/^Monto recibido/) as HTMLInputElement).value).toBe('')
    expect(screen.getByText(NO_COLLECTIONS)).toBeTruthy()
  })

  it('close 409: notice and refetch; 504: retry with the same key', async () => {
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

  it('with the mock on: "Datos de prueba"; the invoices are the receivables ones, with a link to their detail page', async () => {
    vi.stubEnv('VITE_MOCK_CASH', 'true')
    vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
    setup()
    expect(await screen.findByText(MOCK_BADGE)).toBeTruthy()
    const number = await screen.findByRole('link', { name: 'FAC-900001' })
    expect(number.getAttribute('href')).toBe('/receivables/00000000-0000-4000-d000-000100000000')
  })
})

/** Time passes and the user comes back to the tab, which is when the page checks the time without waiting for its timer. */
function advanceTo(iso: string) {
  vi.setSystemTime(new Date(iso))
  act(() => { document.dispatchEvent(new Event('visibilitychange')) })
}

describe('shift duration', () => {
  it('on opening: slider and input in sync, expiry time and a range from 1 to 12', async () => {
    const { user } = setup()
    await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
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
    await waitFor(() => expect(getStatus().textContent).toMatch(/Vence hoy a las 10:03 a\. m\.$/))
  })

  it('warns 15 minutes before and allows extending', async () => {
    const { user } = setup()
    await openCash(user)
    advanceTo('2026-12-23T19:40:00Z')
    expect(screen.queryByRole('button', { name: EXTEND_LABEL })).toBeNull()
    advanceTo('2026-12-23T19:50:00Z')
    await user.click(await screen.findByRole('button', { name: EXTEND_LABEL }))
    const dialog = screen.getByRole('dialog', { name: EXTEND_LABEL })
    // It cannot expire more than 12 hours from now: 11 whole ones.
    expect((within(dialog).getByRole('slider') as HTMLInputElement).max).toBe('11')
    fireEvent.change(within(dialog).getByRole('slider'), { target: { value: '2' } })
    expect(within(dialog).getByText('Vence hoy a las 6:03 p. m.')).toBeTruthy()
    await user.click(within(dialog).getByRole('button', { name: 'Extender' }))
    expect(await screen.findByText('Turno extendido: vence hoy a las 6:03 p. m.')).toBeTruthy()
    await waitFor(() => expect(getStatus().textContent).toMatch(/Vence hoy a las 6:03 p\. m\.$/))
    expect(screen.queryByRole('button', { name: EXTEND_LABEL })).toBeNull()
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('on expiry: no collecting, and after the cash count another shift can be opened', async () => {
    const { user } = setup()
    await openCash(user)
    advanceTo('2026-12-24T14:00:00Z')
    expect(await screen.findByText(EXPIRED_NOTICE)).toBeTruthy()
    expect(screen.getByText(/^Turno vencido, pendiente de arqueo · CAJ-000003 .* · Venció ayer a las 4:03 p\. m\.$/)).toBeTruthy()
    const collectButton = within(await findRow('FAC-900001')).getByRole('button', { name: 'Cobrar' }) as HTMLButtonElement
    expect([collectButton.disabled, collectButton.title]).toEqual([true, COUNT_FIRST])
    await user.click(screen.getByRole('button', { name: COUNT_LABEL }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '2000')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    await screen.findByRole('article', { name: CLOSING_TITLE })
    await openCash(user)
  })

  it('if it expires halfway through a collection: the server rejects it and it is explained', async () => {
    const { user } = setup()
    await openCash(user)
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    vi.setSystemTime(new Date('2026-12-23T20:03:00Z'))
    await user.click(getConfirm())
    expect(await screen.findByText(SESSION_EXPIRED)).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.getByText(EXPIRED_NOTICE)).toBeTruthy()
  })

  it.each([
    ['expired', new Date(NOW.getTime() - 60_000), true], ['without expiry', null, true], ['still valid', new Date(NOW.getTime() + 60_000), false],
  ])("OWNER facing someone else's shift %s", async (_name, expiresAt, allowed) => {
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

  it('ACCOUNTANT sees "Vencido" in the history, but cannot do the cash count', async () => {
    const id = addOtherOpenSession(1, new Date(NOW.getTime() - 9 * 3_600_000), new Date(NOW.getTime() - 60_000))
    const { router } = setup('/cash/sessions', ACCOUNTANT)
    expect(await screen.findByText('Vencido')).toBeTruthy()
    await act(() => router.navigate(`/cash/sessions/${id}`))
    await screen.findByText(`Cajero: ${OTHER_CASHIER}`)
    expect(screen.queryByRole('button', { name: COUNT_LABEL })).toBeNull()
  })
})

describe('shift history and permissions', () => {
  it('CASHIER: sees their shifts, with the previously closed one and its negative difference', async () => {
    setup('/cash/sessions')
    const element = (await screen.findByText('CAJ-000001')).closest('tr') as HTMLElement
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Turno', 'Cajero', 'Apertura', 'Cierre', 'Fondo', 'Esperado', 'Contado', 'Diferencia', 'Estado'])
    expect(within(element).getByText('RD$ -150.00').className).toMatch(/short/)
    expect(within(element).getByText('Cerrado')).toBeTruthy()
    expect(screen.getByText('Solo tus turnos')).toBeTruthy()
    expect(screen.getByLabelText('Estado')).toBeTruthy()
  })

  it('ACCOUNTANT: the menu leads to the history, which they can see; they do not open a register', async () => {
    setup('/cash/sessions', ACCOUNTANT)
    expect(await screen.findByText('CAJ-000001')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Caja' }).getAttribute('href')).toBe('/cash/sessions')
    expect(screen.queryByText('Solo tus turnos')).toBeNull()
    expect(screen.queryByRole('button', { name: 'Abrir caja' })).toBeNull()
  })

  it('ACCOUNTANT at /cash: goes to the history, without opening or collecting', async () => {
    const { router } = setup('/cash', ACCOUNTANT)
    await waitFor(() => expect(router.state.location.pathname).toBe('/cash/sessions'))
    expect(await screen.findByText('CAJ-000001')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Abrir caja' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Cobrar' })).toBeNull()
  })

  it('CASHIER: no "Cajero" filter; only sees their own shifts', async () => {
    setup('/cash/sessions')
    expect(await screen.findByText('CAJ-000001')).toBeTruthy()
    expect(screen.queryByLabelText(CASHIER_FILTER)).toBeNull()
    expect(screen.queryByText(OTHER_CASHIER)).toBeNull()
  })

  it("ACCOUNTANT: filters by cashier and opens the detail of someone else's shift without actions", async () => {
    const { user } = setup('/cash/sessions', ACCOUNTANT)
    expect(await screen.findByRole('cell', { name: OTHER_CASHIER })).toBeTruthy()
    const filter = await screen.findByLabelText(CASHIER_FILTER)
    await waitFor(() => expect(within(filter).getAllByRole('option').map((option) => option.textContent)).toEqual(['Todos', OTHER_CASHIER, 'Usuario de prueba']))
    await user.selectOptions(filter, within(filter).getByRole('option', { name: OTHER_CASHIER }))
    await waitFor(() => expect(screen.queryByText('CAJ-000001')).toBeNull())
    await user.click(screen.getByRole('link', { name: 'CAJ-000002' }))
    expect(await screen.findByRole('heading', { level: 1, name: 'Turno CAJ-000002' })).toBeTruthy()
    expect(screen.getByText(`Cajero: ${OTHER_CASHIER}`)).toBeTruthy()
    for (const action of [GO_TO_CASH, 'Cobrar', 'Arqueo y cierre', 'Abrir caja']) expect(screen.queryByRole('button', { name: action })).toBeNull()
    expect(screen.queryByRole('link', { name: GO_TO_CASH })).toBeNull()
  })

  it("OWNER: operates the register and sees everyone's shifts with the cashier filter", async () => {
    const { user } = setup('/cash', OWNER)
    expect((await screen.findByRole('link', { name: 'Caja' })).getAttribute('href')).toBe('/cash')
    await openCash(user)
    await user.click(screen.getByRole('link', { name: 'Ver turnos' }))
    expect(await screen.findByRole('cell', { name: OTHER_CASHIER })).toBeTruthy()
    expect(screen.getByLabelText(CASHIER_FILTER)).toBeTruthy()
    // Their open shift: the detail leads to the register.
    await user.click(screen.getByRole('link', { name: 'CAJ-000003' }))
    expect(await screen.findByRole('link', { name: GO_TO_CASH })).toBeTruthy()
  })

  it('detail: someone else\'s shift (404) or a missing one is "Turno no encontrado"', async () => {
    setup(`/cash/sessions/${crypto.randomUUID()}`)
    expect(await screen.findByRole('heading', { level: 1, name: SESSION_NOT_FOUND })).toBeTruthy()
  })

  it('VIEWER: does not see the module', async () => {
    setup('/cash/sessions', VIEWER)
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Caja' })).toBeNull()
  })

  it('with the flag off: "Página no encontrada"', async () => {
    vi.stubEnv('VITE_FEATURE_CASH', 'false')
    setup('/cash')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
  })
})

describe('contract with the backend', () => {
  it('GET /current: a 404 is a closed register, without error or notice', async () => {
    setup()
    await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
    await findRow('FAC-900001')
    expect(screen.queryByRole('alert')).toBeNull()
    expect(screen.queryByText(/no tienes un turno/i)).toBeNull()
    expect((screen.getByRole('button', { name: 'Abrir caja' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it.each([403, 503])('GET /current: a %i is shown as an error', async (code) => {
    setup('/cash', CASHIER, [http.get(apiUrl('/companies/1/cash-sessions/current'), () => fail(code))])
    expect(await screen.findByRole('button', { name: 'Reintentar' })).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Abrir caja' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('exact bodies with null and Idempotency-Key when opening, collecting and closing', async () => {
    const seen: { path: string; key: string | null; body: unknown }[] = []
    const captureRequest = ({ request }: { request: Request }) => {
      void request.clone().json().then((body) => seen.push({ path: new URL(request.url).pathname, key: request.headers.get('Idempotency-Key'), body }))
      return undefined
    }
    const { user } = setup()
    server.use(
      http.post(apiUrl('/companies/1/cash-sessions'), captureRequest),
      http.post(apiUrl('/companies/1/cash-sessions/:id/collections'), captureRequest),
      http.post(apiUrl('/companies/1/cash-sessions/:id/close'), captureRequest),
    )
    await openCash(user, '500')
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '1000')
    await user.click(within(editor).getByRole('button', { name: '+ Agregar medio' }))
    await user.selectOptions(within(editor).getAllByLabelText(/^Método\*?$/)[1], 'CARD')
    await user.type(within(editor).getAllByLabelText(/^Monto recibido/)[1], '500')
    await user.click(getConfirm())
    await screen.findByRole('article', { name: RECEIPT_TITLE })
    await user.click(screen.getByRole('button', { name: 'Arqueo y cierre' }))
    const dialog = screen.getByRole('dialog', { name: CLOSE_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '1500')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await user.click(within(dialog).getByRole('button', { name: CONFIRM_CLOSE }))
    await screen.findByRole('article', { name: CLOSING_TITLE })

    await waitFor(() => expect(seen).toHaveLength(3))
    expect(seen.every((request) => UUID.test(request.key ?? ''))).toBe(true)
    expect(new Set(seen.map((request) => request.key)).size).toBe(3)
    expect(seen[0].body).toStrictEqual({ openingFloat: '500.00', durationHours: 8 })
    expect(seen[1].body).toStrictEqual({
      invoiceId: FAC_900012, invoiceVersion: expect.any(Number), tenders: [
        { method: 'CASH', account: ACCOUNT, amount: '1000.00' }, { method: 'CARD', account: accountIdOf(1, 'CARDS_RECEIVABLE'), amount: '500.00' },
      ],
      notes: null, sessionVersion: 0,
    })
    expect(seen[2].body).toStrictEqual({ countedCash: '1500.00', notes: null, version: 1 })
  })

  it('collection: updates the invoice cache with the response and invalidates invoices and receivables', async () => {
    let invoiceReads = 0
    const { user, store } = setup()
    server.use(http.get(apiUrl('/companies/1/invoices/:id'), () => {
      invoiceReads++
      return ok({ id: FAC_900012, number: 'FAC-900012', balance: invoiceReads === 1 ? '2950.00' : '0.00', paymentStatus: invoiceReads === 1 ? 'PENDING' : 'PAID', version: 9 })
    }))
    const subscription = store.dispatch(invoicesApi.endpoints.getInvoice.initiate({ companyId: 1, id: FAC_900012 }))
    await waitFor(() => expect(invoiceReads).toBe(1))
    await openCash(user)
    const editor = await startCollection(user)
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '2950')
    await user.click(getConfirm())
    await screen.findByRole('article', { name: RECEIPT_TITLE })
    const selectCachedInvoice = () => invoicesApi.endpoints.getInvoice.select({ companyId: 1, id: FAC_900012 })(store.getState()).data
    // The response is applied before the re-read, and the re-read arrives (Invoice invalidated).
    await waitFor(() => expect(selectCachedInvoice()).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' }))
    await waitFor(() => expect(invoiceReads).toBe(2))
    // Accounts receivable (list of pending ones): the settled invoice disappears.
    await waitFor(() => expect(within(screen.getByRole('table')).queryByText('FAC-900012')).toBeNull())
    subscription.unsubscribe()
  })

  it('409 on opening: there is already a shift open in another tab → that shift is shown', async () => {
    const { user } = setup()
    await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
    await callDirectly('POST', '/cash-sessions', { openingFloat: '750.00', durationHours: 10 })
    await user.click(screen.getByRole('button', { name: 'Abrir caja' }))
    const dialog = screen.getByRole('dialog', { name: OPEN_TITLE })
    await user.type(within(dialog).getByLabelText(/^Efectivo/), '500')
    await user.click(within(dialog).getByRole('button', { name: 'Confirmar' }))
    await waitFor(() => expect(getStatus().textContent).toBe(`Caja abierta · CAJ-000003 desde el ${formatDateTime(NOW)} · Fondo RD$ 750.00 · Vence hoy a las 6:03 p. m.`))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(await screen.findByText(ALREADY_OPEN)).toBeTruthy()
  })

  it('409 on collecting with the shift closed in another tab → "Caja cerrada" with a notice', async () => {
    const { user } = setup()
    await openCash(user, '0')
    const editor = await startCollection(user)
    const current = await callDirectly('GET', '/cash-sessions/current') as { id: string; version: number }
    await callDirectly('POST', `/cash-sessions/${current.id}/close`, { countedCash: '0.00', notes: null, version: current.version })
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(getConfirm())
    await waitFor(() => expect(getStatus().textContent).toBe('Caja cerrada'))
    expect(await screen.findByText(SESSION_NOT_OPEN)).toBeTruthy()
    expect(screen.queryByRole('dialog', { name: 'Registrar cobro' })).toBeNull()
  })

  it('409 on collecting an invoice settled in another tab → the editor closes with "Esta factura ya fue saldada"', async () => {
    const { user } = setup()
    await openCash(user)
    const editor = await startCollection(user)
    const receivable = await callDirectly('GET', `/receivables/${FAC_900012}`) as { invoiceVersion: number }
    await callDirectly('POST', `/invoices/${FAC_900012}/payments`, {
      amount: '2950.00', paymentDate: '2026-12-23', method: 'CASH', account: ACCOUNT, reference: null, notes: null, invoiceVersion: receivable.invoiceVersion,
    })
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(getConfirm())
    expect(await screen.findByText(ALREADY_PAID)).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'Registrar cobro' })).toBeNull())
    expect(getStatus().textContent).toMatch(/^Caja abierta/)
  })

  it('409 on collecting with the invoice changed → the editor stays with the new balance and version', async () => {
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
    const receivable = await callDirectly('GET', `/receivables/${FAC_900012}`) as { invoiceVersion: number }
    await callDirectly('POST', `/invoices/${FAC_900012}/payments`, {
      amount: '950.00', paymentDate: '2026-12-23', method: 'CASH', account: ACCOUNT, reference: null, notes: null, invoiceVersion: receivable.invoiceVersion,
    })
    await user.type(within(editor).getByLabelText(/^Monto recibido/), '100')
    await user.click(getConfirm())
    expect(await within(editor).findByText(INVOICE_CHANGED)).toBeTruthy()
    expect(await within(editor).findByText(`FAC-900012 · ${CARMEN} · Saldo: RD$ 2,000.00`)).toBeTruthy()
    await waitFor(() => expect((getConfirm() as HTMLButtonElement).disabled).toBe(false))
    await user.click(getConfirm())
    expect(await screen.findByRole('article', { name: RECEIPT_TITLE })).toBeTruthy()
    expect(keys[1]).not.toBe(keys[0])
    expect(bodies[1].invoiceVersion).toBe(bodies[0].invoiceVersion + 1)
  })
})

describe('cash sales and refunds', () => {
  it("lists the ones that changed the shift's cash, and nothing if there are none", () => {
    const session = { sales: [{ number: 'FAC-000009', customerName: 'Ana', amount: '590.00' }], refunds: [] } as unknown as CashSessionDetail
    render(<CashDocuments session={session} />)
    expect(screen.getByRole('list', { name: CASH_SALES_TITLE }).textContent).toBe('FAC-000009AnaRD$ 590.00')
    expect(screen.queryByText(CASH_REFUNDS_TITLE)).toBeNull()
  })
})
