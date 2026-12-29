// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { invoicesApi } from '@/features/invoices/api/invoicesApi'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { inShift, NO_SHIFT } from './model/texts'
import { MOCK_LINK_HINT } from './InvoiceLink'
import { AMOUNT_OVER_BALANCE } from './model/schemas'
import { NO_PAYMENTS, NO_PAYMENTS_ACCESS, NOT_A_RECEIVABLE } from './ReceivableDetailPage'
import { INCLUDE_PAID, MOCK_BADGE } from './ReceivablesListPage'
import { ALREADY_PAID, CHANGED, UNCERTAIN } from './RegisterPaymentModal'

/** Pantallas de cuentas por cobrar sobre las rutas reales, con el menú y los mocks de clientes y cuentas por cobrar. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
  // Los enlaces a facturas exigen el módulo de facturación activo; no depender de .env.local.
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_MOCK_RECEIVABLES', 'false')
})
afterEach(() => {
  server.resetHandlers()
  resetReceivablesMock()
  resetMovementsMock()
  resetCustomersMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const CASHIER = ['RECEIVABLES_READ', 'PAYMENTS_READ', 'PAYMENTS_CREATE', 'INVOICES_READ', 'CUSTOMERS_READ']
const BILLER = ['RECEIVABLES_READ', 'PAYMENTS_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ']
const VIEWER = ['RECEIVABLES_READ', 'PAYMENTS_READ', 'INVOICES_READ', 'CUSTOMERS_READ']
const ACCOUNTANT = ['RECEIVABLES_READ', 'RECEIVABLES_MANAGE', 'PAYMENTS_READ', 'INVOICES_READ', 'CUSTOMERS_READ']
const idOf = (i: number) => `00000000-0000-4000-d000-0001${String(i).padStart(8, '0')}`
/** FAC-900001: Sarai Rodríguez, RD$ 18,500.00 pendientes, vence en 20 días. */
const FIRST = idOf(0)
/** FAC-900003: Ana Pérez 1, parcial, vence hoy. */
const PARTIAL = idOf(2)
const PAYMENTS_URL = apiUrl(`/companies/1/invoices/${FIRST}/payments`)

function setup(entry: string, { permissions = CASHIER } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'CASHIER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    ...createReceivablesHandlers({ latencyMs: 0 }),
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

/** Otra sesión registra un cobro directamente en la API. */
async function payElsewhere(invoiceId: string, amount: string) {
  const headers = { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }
  const d = await (await fetch(apiUrl(`/companies/1/receivables/${invoiceId}`), { headers })).json() as { data: { invoiceVersion: number } }
  const response = await fetch(apiUrl(`/companies/1/invoices/${invoiceId}/payments`), {
    method: 'POST', headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ amount, paymentDate: todayIso(), method: 'CASH', account: ACCOUNT, invoiceVersion: d.data.invoiceVersion }),
  })
  expect(response.status).toBe(201)
}

const select = (label: string) => screen.getByLabelText(label) as HTMLSelectElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((o) => o.text)
const indicator = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const search = (router: ReturnType<typeof setup>['router']) => new URLSearchParams(router.state.location.search)
const dialog = () => screen.getByRole('dialog', { name: 'Registrar cobro' })
const ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
/** Espera el formulario y elige la cuenta: con dos cajas, no se propone ninguna. */
async function formReady(user: ReturnType<typeof userEvent.setup>) {
  await within(dialog()).findByRole('option', { name: 'Caja general' })
  await user.selectOptions(within(dialog()).getByLabelText(/^Cuenta/), ACCOUNT)
  await user.click(within(dialog()).getByLabelText(/^Monto/))
}

describe('listado', () => {
  it('encabezado, menú, indicadores, filtros y columnas de la maqueta, sin "Sin conexión al backend"', async () => {
    setup('/receivables')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Cuentas por cobrar' })).toBeTruthy()
    expect(screen.getByText('Quién te debe, cuánto y desde cuándo. Registra aquí transferencias, cheques y retenciones.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Cuentas por cobrar' }).getAttribute('href')).toBe('/receivables')
    expect(screen.getByPlaceholderText('Buscar cliente, factura o NCF')).toBeTruthy()
    expect(optionsOf(select('Estado'))).toEqual(['Todos', 'Pendiente', 'Parcial', 'Vencida', 'Pagada'])
    expect(optionsOf(select('Antigüedad'))).toEqual(['Toda la antigüedad', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días'])
    expect(screen.getByLabelText('Cliente')).toBeTruthy()
    expect(screen.queryByLabelText('Filtrar registros')).toBeNull()
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Cliente', 'Documento', 'Vencimiento', 'Monto original', 'Saldo', 'Estado', 'Acciones'])
    expect(await screen.findByText('Mostrando 13 de 13 registros')).toBeTruthy()
    for (const label of ['Saldo pendiente', 'Vencido', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Cobrado en el período']) {
      expect(indicator(label)).toMatch(/^RD\$ /)
    }
    expect(screen.getByText('Vencido', { selector: 'small' }).nextElementSibling?.className).toMatch(/danger/)
    expect(screen.queryByText('Sin conexión al backend')).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('una fila vencida dice "vencida hace N días" en rojo, con NCF bajo el número', async () => {
    setup('/receivables')
    const row = (await screen.findByText('FAC-900011')).closest('tr') as HTMLElement
    expect(within(row).getByText('B0100090011')).toBeTruthy()
    expect(within(row).getByText(/^vencida hace 130 días$/)).toBeTruthy()
    expect(within(row).getByText('Vencida')).toBeTruthy()
  })

  it('filtros en la URL: estado, clic en un tramo (y otro clic lo quita) e "Incluir pagadas"', async () => {
    const { router, user } = setup('/receivables')
    await screen.findByText('Mostrando 13 de 13 registros')
    await user.selectOptions(select('Estado'), 'Vencida')
    expect(search(router).get('status')).toBe('OVERDUE')
    expect((screen.getByLabelText(INCLUDE_PAID) as HTMLInputElement).disabled).toBe(true)
    await user.selectOptions(select('Estado'), 'Todos')

    const tramo = screen.getByRole('button', { name: /31–60 días/ })
    await user.click(tramo)
    expect(search(router).get('aging')).toBe('D31_60')
    expect(tramo.getAttribute('aria-pressed')).toBe('true')
    expect(select('Antigüedad').value).toBe('D31_60')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    await user.click(tramo)
    expect(search(router).get('aging')).toBeNull()

    await user.click(screen.getByLabelText(INCLUDE_PAID))
    expect(search(router).get('includePaid')).toBe('true')
    expect(await screen.findByText('Mostrando 15 de 15 registros')).toBeTruthy()
  })

  it('al abrir con filtros en la URL, los aplica (cliente incluido)', async () => {
    setup('/receivables?customerId=00000000-0000-4000-9000-000100000000&status=PENDING')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    expect(screen.getAllByRole('row').slice(1).every((tr) => within(tr).queryByText('Sarai Rodríguez'))).toBe(true)
    expect(select('Estado').value).toBe('PENDING')
  })

  it('"Ver detalle" lleva a la ficha', async () => {
    const { router, user } = setup('/receivables')
    const row = (await screen.findByText('FAC-900001')).closest('tr') as HTMLElement
    await user.click(within(row).getByRole('link', { name: 'Ver detalle' }))
    expect(router.state.location.pathname).toBe(`/receivables/${FIRST}`)
    expect(await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })).toBeTruthy()
  })
})

describe('ficha', () => {
  it('indicadores, datos, historial y enlace a la factura (con backend real)', async () => {
    setup(`/receivables/${PARTIAL}`)
    await screen.findByRole('heading', { name: 'FAC-900003 · Ana Pérez 1' })
    expect(indicator('Total')).toBe('RD$ 11,505.00')
    expect(indicator('Cobrado')).toBe('RD$ 3,835.00')
    expect(indicator('Saldo')).toBe('RD$ 7,670.00')
    expect(screen.getByText('Parcial')).toBeTruthy()
    expect(screen.getByText('Días de atraso', { selector: 'dt' }).nextElementSibling?.textContent).toBe('0')
    expect(screen.getByRole('link', { name: 'Ver factura' }).getAttribute('href')).toBe(`/invoices/${PARTIAL}`)
    const history = screen.getByRole('region', { name: 'Historial de cobros' })
    expect(within(history).getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Recibo', 'Fecha', 'Método', 'Referencia', 'Monto', 'Registrado por'])
    expect(within(history).getByText('REC-000001')).toBeTruthy()
    expect(within(history).getByText('Transferencia')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/receivables')
  })

  it('sin cobros: "Aún no hay cobros registrados"', async () => {
    setup(`/receivables/${FIRST}`)
    expect(await screen.findByText(NO_PAYMENTS)).toBeTruthy()
  })
})

describe('mock autónomo', () => {
  it('marca "Datos de prueba" y deshabilita los enlaces a las facturas', async () => {
    vi.stubEnv('VITE_MOCK_RECEIVABLES', 'true')
    const { user } = setup('/receivables')
    const number = await screen.findByText('FAC-900001')
    expect(screen.getByText(MOCK_BADGE)).toBeTruthy()
    expect(number.tagName).toBe('SPAN')
    expect(number.getAttribute('aria-disabled')).toBe('true')
    expect(number.getAttribute('title')).toBe(MOCK_LINK_HINT)
    expect(screen.queryAllByRole('link').some((a) => a.getAttribute('href')?.startsWith('/invoices/'))).toBe(false)
    await user.click(within(number.closest('tr') as HTMLElement).getByRole('link', { name: 'Ver detalle' }))
    const viewInvoice = await screen.findByRole('button', { name: 'Ver factura' }) as HTMLButtonElement
    expect(viewInvoice.disabled).toBe(true)
  })

  it('con el backend real, el número enlaza a la factura', async () => {
    setup('/receivables')
    expect((await screen.findByRole('link', { name: 'FAC-900001' })).getAttribute('href')).toBe(`/invoices/${FIRST}`)
  })
})

describe('registrar cobro', () => {
  async function openFromDetail(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    const opener = screen.getByRole('button', { name: 'Registrar cobro' })
    await user.click(opener)
    await formReady(user)
    return opener
  }
  const amount = () => within(dialog()).getByLabelText(/^Monto/) as HTMLInputElement
  const submit = () => within(dialog()).getByRole('button', { name: 'Registrar cobro' }) as HTMLButtonElement

  it('por defecto el saldo completo y hoy; muestra el saldo después y bloquea un monto mayor que el saldo', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    // Con el foco dentro, el monto se ve sin formato.
    expect(amount().value).toBe('18500.00')
    const date = within(dialog()).getByLabelText(/^Fecha/) as HTMLInputElement
    expect(date.value).toBe(todayIso())
    expect(date.max).toBe(todayIso())
    expect(date.min).toBe(screen.getByText('Fecha de emisión', { selector: 'dt' }).nextElementSibling?.textContent?.split('/').reverse().join('-'))
    expect(within(dialog()).getByText(/Saldo después del cobro/).textContent).toBe('Saldo después del cobro: RD$ 0.00')

    await user.clear(amount())
    await user.type(amount(), '1000.10')
    expect(within(dialog()).getByText(/Saldo después del cobro/).textContent).toBe('Saldo después del cobro: RD$ 17,499.90')

    await user.clear(amount())
    await user.type(amount(), '18500.01')
    expect(await within(dialog()).findByText(AMOUNT_OVER_BALANCE)).toBeTruthy()
    expect(submit().disabled).toBe(true)
    await user.click(within(dialog()).getByRole('button', { name: 'Saldo completo' }))
    expect(amount().value).toBe('18,500.00')
    expect(submit().disabled).toBe(false)
  })

  it('el cliente retuvo: primero el pago con retención y luego solo la constancia, sin cuenta', async () => {
    const bodies: Record<string, unknown>[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(apiUrl(`/companies/1/invoices/${FIRST}/payments`), async ({ request }) => { bodies.push(await request.clone().json() as Record<string, unknown>) }))
    await openFromDetail(user)
    await user.clear(amount())
    await user.type(amount(), '10000')
    await user.click(within(dialog()).getByLabelText('El cliente retuvo impuestos'))
    await user.type(within(dialog()).getByLabelText(/^ISR retenido/), '500')
    expect(within(dialog()).getByText(/Dinero que entra/).textContent).toBe('Dinero que entra: RD$ 9,500.00')
    await user.click(submit())
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ amount: '10000.00', isrWithheld: '500.00', itbisWithheld: '0.00', method: 'CASH' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    const indicator = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
    await waitFor(() => expect(indicator('ISR retenido')).toBe('RD$ 500.00'))

    await user.click(screen.getByRole('button', { name: 'Registrar cobro' }))
    await formReady(user)
    await user.clear(amount())
    await user.type(amount(), '300')
    await user.click(within(dialog()).getByLabelText('El cliente retuvo impuestos'))
    await user.type(within(dialog()).getByLabelText(/^ITBIS retenido/), '300')
    expect(within(dialog()).queryByLabelText(/^Método/)).toBeNull()
    expect(within(dialog()).queryByLabelText(/^Cuenta/)).toBeNull()
    await user.click(submit())
    await waitFor(() => expect(bodies).toHaveLength(2))
    expect(bodies[1]).not.toHaveProperty('method')
    expect(bodies[1]).not.toHaveProperty('account')
    expect(await screen.findByText('Solo retención')).toBeTruthy()
  })

  it('la cuenta es obligatoria; se propone solo si es la única del tipo del método', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    const account = () => within(dialog()).getByLabelText(/^Cuenta/) as HTMLSelectElement
    await user.selectOptions(within(dialog()).getByLabelText(/^Método/), 'Tarjeta')
    await waitFor(() => expect(account().value).toBe(accountIdOf(1, 'CARDS_RECEIVABLE')))
    await user.selectOptions(within(dialog()).getByLabelText(/^Método/), 'Cheque')
    await waitFor(() => expect(account().value).toBe(''))
    await user.type(within(dialog()).getByLabelText(/^Referencia/), 'CHK-1')
    await user.click(submit())
    expect(await within(dialog()).findByText('Es obligatorio')).toBeTruthy()
    // Al pasar de cheque a transferencia, el banco elegido se conserva.
    await user.selectOptions(account(), 'Banreservas')
    await user.selectOptions(within(dialog()).getByLabelText(/^Método/), 'Transferencia')
    expect(account().value).toBe(accountIdOf(1, 'BANRESERVAS'))
  })

  it('si las cuentas no cargan, avisa y permite reintentar', async () => {
    let failing = true
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl('/companies/1/money-accounts'), () => (failing ? fail(503) : undefined)))
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    await user.click(screen.getByRole('button', { name: 'Registrar cobro' }))
    expect(await within(dialog()).findByText(/^No se pudieron cargar las cuentas/)).toBeTruthy()
    failing = false
    await user.click(within(dialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await within(dialog()).findByRole('option', { name: 'Caja general' })).toBeTruthy()
  })

  it('en efectivo dice si el dinero contará en el arqueo', async () => {
    vi.stubEnv('VITE_FEATURE_CASH', 'true')
    let session: unknown = null
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl('/companies/1/cash-sessions/current'), () => (session ? ok(session) : fail(404))))
    await openFromDetail(user)
    expect(await within(dialog()).findByText(new RegExp(NO_SHIFT))).toBeTruthy()
    await user.selectOptions(within(dialog()).getByLabelText(/^Método/), 'Transferencia')
    expect(within(dialog()).queryByText(new RegExp(NO_SHIFT))).toBeNull()
    cleanup()
    session = { id: 's1', number: 'CAJ-000009', status: 'OPEN', openedAt: new Date().toISOString() }
    const again = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl('/companies/1/cash-sessions/current'), () => ok(session)))
    await openFromDetail(again.user)
    expect(await within(dialog()).findByText(inShift('CAJ-000009'))).toBeTruthy()
  })

  it('la referencia es obligatoria con transferencia y no se pide en efectivo', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    expect(within(dialog()).queryByLabelText(/^Referencia/)).toBeNull()
    await user.selectOptions(within(dialog()).getByLabelText(/^Método/), 'Transferencia')
    await user.click(submit())
    expect(await within(dialog()).findByText('Es obligatoria con transferencia o cheque')).toBeTruthy()
  })

  it('doble clic: un solo cobro; tras el éxito, toast, cierra y refresca saldo e historial', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await openFromDetail(user)
    await user.clear(amount())
    await user.type(amount(), '500')
    await user.dblClick(submit())
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(1)
    expect(screen.queryByRole('dialog')).toBeNull()
    await waitFor(() => expect(indicator('Saldo')).toBe('RD$ 18,000.00'))
    expect(screen.getByText('REC-000007')).toBeTruthy()
    expect(screen.getByText('Usuario de prueba')).toBeTruthy()
  })

  it('409 por versión: relee, avisa, conserva el monto y reintenta con una clave nueva', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '8500.00')
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await user.clear(amount())
    await user.type(amount(), '100')
    await user.click(submit())
    expect(await within(dialog()).findByText(CHANGED)).toBeTruthy()
    // El saldo nuevo llega con la relectura; con él (y la versión nueva) el cobro ya pasa.
    expect(await within(dialog()).findByText('RD$ 10,000.00')).toBeTruthy()
    expect(amount().value).toBe('100.00')
    await user.click(submit())
    expect(await screen.findByText('Cobro REC-000008 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).not.toBe(keys[0])
  })

  it('409 con la factura ya pagada: cierra el modal y avisa', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '18500.00')
    await user.click(submit())
    expect(await screen.findByText(ALREADY_PAID)).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it('409: el monto escrito se revalida contra el saldo nuevo', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '8500.00')
    await user.clear(amount())
    await user.type(amount(), '15000')
    await user.click(submit())
    expect(await within(dialog()).findByText(CHANGED)).toBeTruthy()
    expect(await within(dialog()).findByText(AMOUNT_OVER_BALANCE)).toBeTruthy()
    expect(submit().disabled).toBe(true)
  })

  it('cuerpo exacto del POST: solo el contrato, con invoiceVersion y null en lo vacío', async () => {
    const bodies: unknown[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, async ({ request }) => { bodies.push(await request.clone().json()) }))
    await openFromDetail(user)
    await user.clear(amount())
    await user.type(amount(), '500')
    await user.click(submit())
    await screen.findByText('Cobro REC-000007 registrado')
    expect(bodies).toEqual([{ amount: '500.00', paymentDate: todayIso(), method: 'CASH', account: ACCOUNT, reference: null, notes: null, invoiceVersion: expect.any(Number) as number }])
  })

  it('la respuesta del POST actualiza el detalle en caché sin esperar la relectura, e invalida la factura', async () => {
    let invoiceReads = 0
    const { store, user } = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl(`/companies/1/invoices/${FIRST}`), () => { invoiceReads += 1; return ok({ id: FIRST }) }))
    const invoice = store.dispatch(invoicesApi.endpoints.getInvoice.initiate({ companyId: 1, id: FIRST }))
    await waitFor(() => expect(invoiceReads).toBe(1))
    await openFromDetail(user)
    // A partir de aquí la relectura del detalle no llega: lo que se ve sale de la respuesta del POST.
    server.use(http.get(apiUrl(`/companies/1/receivables/${FIRST}`), () => delay('infinite')))
    await user.clear(amount())
    await user.type(amount(), '500')
    await user.click(submit())
    await screen.findByText('Cobro REC-000007 registrado')
    await waitFor(() => expect(indicator('Saldo')).toBe('RD$ 18,000.00'))
    expect(indicator('Cobrado')).toBe('RD$ 500.00')
    expect(screen.getByText('REC-000007')).toBeTruthy()
    expect(screen.getByText('Parcial')).toBeTruthy()
    await waitFor(() => expect(invoiceReads).toBe(2))
    invoice.unsubscribe()
  })

  it('504: "Reintentar" repite el cobro con la misma Idempotency-Key, sin duplicarlo', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      if (keys.length === 1) return fail(504)
    }))
    await openFromDetail(user)
    await user.click(submit())
    expect(await within(dialog()).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(dialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
    expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('cada apertura del modal usa una clave nueva', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await openFromDetail(user)
    await user.clear(amount())
    await user.type(amount(), '10')
    await user.click(submit())
    await screen.findByText('Cobro REC-000007 registrado')
    await user.click(await screen.findByRole('button', { name: 'Registrar cobro' }))
    await formReady(user)
    await user.clear(amount())
    await user.type(amount(), '10')
    await user.click(submit())
    await screen.findByText('Cobro REC-000008 registrado')
    expect(new Set(keys).size).toBe(2)
  })

  it('foco: entra en el monto, Escape cierra y vuelve al botón que lo abrió', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    const opener = screen.getByRole('button', { name: 'Registrar cobro' })
    await user.click(opener)
    await within(dialog()).findByLabelText(/^Monto/)
    expect(document.activeElement).toBe(amount())
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.activeElement).toBe(opener)
  })

  it('desde el listado: solo en filas con saldo, y el toast al terminar', async () => {
    const { user } = setup('/receivables?includePaid=true')
    await screen.findByText('Mostrando 15 de 15 registros')
    const paidRow = within(screen.getByRole('table')).getAllByText('Pagada')[0].closest('tr') as HTMLElement
    expect(within(paidRow).queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    const row = screen.getByText('FAC-900001').closest('tr') as HTMLElement
    await user.click(within(row).getByRole('button', { name: 'Registrar cobro' }))
    await formReady(user)
    await user.click(submit())
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    await waitFor(() => expect(within(screen.getByText('FAC-900001').closest('tr') as HTMLElement).getByText('Pagada')).toBeTruthy())
  })
})

describe('recordatorio de cobro', () => {
  const open = async (user: ReturnType<typeof userEvent.setup>) => {
    await user.click(await screen.findByRole('button', { name: 'Enviar recordatorio' }))
    return within(screen.getByRole('dialog', { name: 'Enviar recordatorio de pago' }))
  }

  it('se envía al correo del cliente, avisa a cuál y no deja enviar otro hoy', async () => {
    const { user } = setup(`/receivables/${FIRST}`, { permissions: ACCOUNTANT })
    const bodies: unknown[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.url.endsWith('/reminders')) void request.clone().json().then((b) => bodies.push(b))
    })
    const box = await open(user)
    expect(box.getByText(/FAC-900001 y su saldo de RD\$\s?18,500\.00/)).toBeTruthy()
    await user.click(box.getByLabelText('Incluir todo lo que tiene vencido'))
    await user.click(box.getByRole('button', { name: 'Enviar' }))
    expect(await screen.findByText(/^Recordatorio enviado a .+@/)).toBeTruthy()
    expect(bodies).toEqual([{ includeOverdue: true }])
    server.events.removeAllListeners()
    expect(await screen.findByText('Último recordatorio')).toBeTruthy()
    expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Enviar recordatorio' }).disabled).toBe(true)
  })

  it('un rechazo se explica en el diálogo', async () => {
    const { user } = setup(`/receivables/${FIRST}`, { permissions: ACCOUNTANT })
    server.use(http.post(apiUrl(`/companies/1/receivables/${FIRST}/reminders`),
      () => fail(400, 'Error de validación', 'customerId: El cliente no tiene correo. Agrégalo en su ficha')))
    const box = await open(user)
    await user.click(box.getByRole('button', { name: 'Enviar' }))
    expect(await box.findByText('El cliente no tiene correo. Agrégalo en su ficha')).toBeTruthy()
  })

  it('no aparece sin permiso ni en una cuenta pagada', async () => {
    setup(`/receivables/${FIRST}`)
    await screen.findByRole('button', { name: 'Registrar cobro' })
    expect(screen.queryByRole('button', { name: 'Enviar recordatorio' })).toBeNull()
    cleanup()
    setup(`/receivables/${idOf(13)}`, { permissions: ACCOUNTANT })
    await screen.findByText('REC-000004')
    expect(screen.queryByRole('button', { name: 'Enviar recordatorio' })).toBeNull()
  })
})

describe('recordatorios automáticos', () => {
  const NAME = 'Recordatorios automáticos'
  const box = () => within(screen.getByRole('dialog', { name: NAME }))
  const checkbox = async (label: string) => await box().findByLabelText<HTMLInputElement>(label)

  it('se eligen los días, se guardan y se pueden desactivar', async () => {
    const { user } = setup('/receivables', { permissions: ACCOUNTANT })
    await user.click(await screen.findByRole('button', { name: NAME }))
    expect((await checkbox('El día que vence')).checked).toBe(false)
    expect(box().getByRole<HTMLButtonElement>('button', { name: 'Guardar' }).disabled).toBe(true)
    await user.click(box().getByLabelText('7 días después'))
    await user.click(box().getByLabelText('3 días antes de vencer'))
    await user.click(box().getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText('Recordatorios automáticos guardados')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: NAME }))
    expect((await checkbox('3 días antes de vencer')).checked).toBe(true)
    await user.click(box().getByLabelText('3 días antes de vencer'))
    await user.click(box().getByLabelText('7 días después'))
    await user.click(box().getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText('Recordatorios automáticos desactivados')).toBeTruthy()
  })

  it('sin el plan Pro lo explica y solo deja quitar días', async () => {
    const { user } = setup('/receivables', { permissions: ACCOUNTANT })
    server.use(http.get(apiUrl('/companies/1/receivables/reminder-schedule'), () => ok({ days: [7], included: false })))
    await user.click(await screen.findByRole('button', { name: NAME }))
    expect((await checkbox('7 días después')).disabled).toBe(false)
    expect(box().getByLabelText<HTMLInputElement>('El día que vence').disabled).toBe(true)
    expect(box().getByText('Los recordatorios de cobro por correo son del plan Pro.')).toBeTruthy()
  })

  it('sin RECEIVABLES_MANAGE no aparece', async () => {
    setup('/receivables')
    await screen.findByText('Mostrando 13 de 13 registros')
    expect(screen.queryByRole('button', { name: NAME })).toBeNull()
  })
})

describe('permisos', () => {
  it('CASHIER: ve y cobra', async () => {
    setup(`/receivables/${FIRST}`, { permissions: CASHIER })
    expect(await screen.findByRole('button', { name: 'Registrar cobro' })).toBeTruthy()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it.each([['BILLER', BILLER], ['ACCOUNTANT', ACCOUNTANT], ['VIEWER', VIEWER]])('%s: ve el listado y la ficha, pero no cobra', async (_role, permissions) => {
    setup('/receivables', { permissions })
    await screen.findByText('Mostrando 13 de 13 registros')
    expect(screen.queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    cleanupAndOpen(`/receivables/${FIRST}`, permissions)
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    expect(screen.queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it('sin PAYMENTS_READ: no ve el historial, sino un aviso', async () => {
    setup(`/receivables/${PARTIAL}`, { permissions: ['RECEIVABLES_READ'] })
    expect(await screen.findByText(NO_PAYMENTS_ACCESS)).toBeTruthy()
    expect(screen.queryByText('REC-000001')).toBeNull()
  })

  it('sin RECEIVABLES_READ: sin menú y "Sin acceso"; con el flag apagado, "Página no encontrada"', async () => {
    setup('/receivables', { permissions: ['INVOICES_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Cuentas por cobrar' })).toBeNull()
  })

  it('con el flag apagado, la ruta no existe', async () => {
    vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'false')
    setup('/receivables')
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
  })
})

describe('contrato del backend', () => {
  const LIST_URL = apiUrl('/companies/1/receivables')

  it('includePaid solo sin status; los filtros van a la petición', async () => {
    const urls: URL[] = []
    const { user } = setup('/receivables?includePaid=true&aging=D1_30')
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(urls.at(-1)?.searchParams.get('includePaid')).toBe('true')
    expect(urls.at(-1)?.searchParams.get('aging')).toBe('D1_30')
    await user.selectOptions(select('Estado'), 'Pagada')
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('status')).toBe('PAID'))
    expect(urls.at(-1)?.searchParams.has('includePaid')).toBe(false)
    await user.click(screen.getByRole('button', { name: /61–90 días/ }))
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('aging')).toBe('D61_90'))
  })

  it('muestra daysOverdue y los tramos del servidor sin recalcularlos', async () => {
    const zero = '0.00'
    setup('/receivables')
    server.use(http.get(LIST_URL, () => ok({
      items: [{
        invoiceId: FIRST, invoiceNumber: 'FAC-000777', ncf: 'B0100000777', customerId: 'c1', customerName: 'Cliente Servidor',
        // Vence en el futuro según el navegador, pero el servidor dice 7 días de atraso: manda el servidor.
        issueDate: '2026-01-01', dueDate: '2099-01-01', total: '777.00', credited: '0.00', collected: zero, balance: '777.00',
        paymentStatus: 'PENDING', daysOverdue: 7,
      }],
      page: 0, size: 20, totalElements: 1, totalPages: 1,
      summary: { outstanding: '777.00', overdue: '777.00', current: zero, d1_30: zero, d31_60: zero, d61_90: '777.00', d90Plus: zero, collectedInRange: zero },
    })))
    const row = (await screen.findByText('FAC-000777')).closest('tr') as HTMLElement
    expect(within(row).getByText('vencida hace 7 días')).toBeTruthy()
    expect(indicator('61–90 días')).toBe('RD$ 777.00')
    expect(indicator('1–30 días')).toBe('RD$ 0.00')
  })

  it('404: "No es una cuenta por cobrar", con "Ver factura" si existe en facturación', async () => {
    const CASH_INVOICE = '00000000-0000-4000-a000-00000000cafe'
    server.use(http.get(apiUrl(`/companies/1/invoices/${CASH_INVOICE}`), () => ok({ id: CASH_INVOICE })))
    setup(`/receivables/${CASH_INVOICE}`)
    expect(await screen.findByText(NOT_A_RECEIVABLE)).toBeTruthy()
    expect((await screen.findByRole('link', { name: 'Ver factura' })).getAttribute('href')).toBe(`/invoices/${CASH_INVOICE}`)
  })

  it('404 de un id que tampoco es factura: sin "Ver factura"', async () => {
    const MISSING = '00000000-0000-4000-a000-00000000dead'
    server.use(http.get(apiUrl(`/companies/1/invoices/${MISSING}`), () => fail(404)))
    setup(`/receivables/${MISSING}`)
    expect(await screen.findByText(NOT_A_RECEIVABLE)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ver factura' })).toBeNull()
  })

  it('sin INVOICES_READ el número de documento no enlaza', async () => {
    setup('/receivables', { permissions: ['RECEIVABLES_READ', 'PAYMENTS_READ', 'CUSTOMERS_READ'] })
    const number = await screen.findByText('FAC-900001')
    expect(number.closest('a')).toBeNull()
  })

  it('sin PAYMENTS_READ, aunque payments llegue vacío, el aviso es de permiso y no el estado vacío', async () => {
    setup(`/receivables/${FIRST}`, { permissions: ['RECEIVABLES_READ', 'INVOICES_READ'] })
    expect(await screen.findByText(NO_PAYMENTS_ACCESS)).toBeTruthy()
    expect(screen.queryByText(NO_PAYMENTS)).toBeNull()
  })
})

/** Vuelve a montar en otra ruta con los mismos permisos (dos pantallas en un mismo test). */
function cleanupAndOpen(entry: string, permissions: string[]) {
  cleanup()
  setup(entry, { permissions })
}

describe('antigüedad por cliente', () => {
  const READER = ['RECEIVABLES_READ', 'CUSTOMERS_READ']

  it('del listado al reporte: una fila por cliente y los mismos totales', async () => {
    const { router, user } = setup('/receivables')
    await screen.findByRole('table')
    await waitFor(() => expect(indicator('Saldo pendiente')).toMatch(/^RD/))
    const outstanding = indicator('Saldo pendiente')
    await user.click(screen.getByRole('link', { name: 'Antigüedad por cliente' }))
    expect(router.state.location.pathname).toBe('/receivables/by-customer')
    await screen.findByText(/^Saldos al /)
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Cliente', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Saldo pendiente', 'Acciones'])
    expect(indicator('Saldo pendiente')).toBe(outstanding)
    const names = screen.getAllByRole('row').slice(1).map((tr) => within(tr).getAllByRole('cell')[0].textContent)
    expect(new Set(names).size).toBe(names.length)
  })

  it('un importe abre el listado con ese cliente y ese tramo', async () => {
    const { router, user } = setup('/receivables/by-customer')
    await screen.findByText(/^Saldos al /)
    const amount = screen.getAllByRole('link').find((a) => a.getAttribute('href')?.includes('aging=D31_60')) as HTMLElement
    const text = amount.textContent
    await user.click(amount)
    expect(router.state.location.pathname).toBe('/receivables')
    expect(search(router).get('customerId')).toBeTruthy()
    await waitFor(() => expect(indicator('Saldo pendiente')).toBe(text))
  })

  it('"Exportar CSV" exige REPORTS_EXPORT y lleva la fecha de los saldos', async () => {
    setup('/receivables/by-customer', { permissions: READER })
    await screen.findByText(/^Saldos al /)
    expect(screen.queryByRole('button', { name: 'Exportar CSV' })).toBeNull()
    cleanup()

    const names: string[] = []
    const blobs: Blob[] = []
    Object.assign(URL, { createObjectURL: (b: Blob) => { blobs.push(b); return 'blob:x' }, revokeObjectURL: () => undefined })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { names.push(this.download) })
    const { user } = setup('/receivables/by-customer', { permissions: [...READER, 'REPORTS_EXPORT'] })
    await screen.findByText(/^Saldos al /)
    await user.click(screen.getByRole('button', { name: 'Exportar CSV' }))
    await waitFor(() => expect(names).toEqual([`antiguedad_por_cobrar_${todayIso()}.csv`]))
    const lines = (await blobs[0].text()).split('\r\n')
    expect(lines[0]).toContain('"Cliente";"Por vencer";"1–30 días"')
    expect(lines.length).toBe(screen.getAllByRole('row').length)
    click.mockRestore()
  })

  it('sin permiso no se abre', async () => {
    setup('/receivables/by-customer', { permissions: ['CUSTOMERS_READ'] })
    await waitFor(() => expect(screen.queryByRole('table')).toBeNull())
    expect(screen.queryByRole('heading', { name: 'Antigüedad por cliente' })).toBeNull()
  })
})
