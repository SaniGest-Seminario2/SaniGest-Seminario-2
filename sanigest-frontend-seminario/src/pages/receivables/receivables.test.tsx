// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { invoicesApi } from '@/apis/invoices/invoicesApi'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { inShift, NO_SHIFT, MOCK_LINK_HINT, NO_PAYMENTS, NO_PAYMENTS_ACCESS, NOT_A_RECEIVABLE, INCLUDE_PAID, MOCK_BADGE, ALREADY_PAID, CHANGED, UNCERTAIN } from '@/constants/receivables'
import { AMOUNT_OVER_BALANCE } from '@/schemas/receivables'

/** Accounts receivable screens on the real routes, with the menu and the customer and accounts receivable mocks. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
  // The links to invoices require the invoicing module to be active; do not depend on .env.local.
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
const idOf = (index: number) => `00000000-0000-4000-d000-0001${String(index).padStart(8, '0')}`
/** FAC-900001: Sarai Rodríguez, RD$ 18,500.00 outstanding, due in 20 days. */
const FIRST = idOf(0)
/** FAC-900003: Ana Pérez 1, partial, due today. */
const PARTIAL = idOf(2)
const PAYMENTS_URL = apiUrl(`/companies/1/invoices/${FIRST}/payments`)

function setup(entry: string, { permissions = CASHIER } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'CASHIER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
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

/** Another session records a collection directly in the API. */
async function payElsewhere(invoiceId: string, amount: string) {
  const headers = { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }
  const day = await (await fetch(apiUrl(`/companies/1/receivables/${invoiceId}`), { headers })).json() as { data: { invoiceVersion: number } }
  const response = await fetch(apiUrl(`/companies/1/invoices/${invoiceId}/payments`), {
    method: 'POST', headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ amount, paymentDate: todayIso(), method: 'CASH', account: ACCOUNT, invoiceVersion: day.data.invoiceVersion }),
  })
  expect(response.status).toBe(201)
}

const getSelect = (label: string) => screen.getByLabelText(label) as HTMLSelectElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((option) => option.text)
const indicatorValue = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const currentSearch = (router: ReturnType<typeof setup>['router']) => new URLSearchParams(router.state.location.search)
const getDialog = () => screen.getByRole('dialog', { name: 'Registrar cobro' })
const ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
/** Waits for the form and chooses the account: with two cash accounts, none is suggested. */
async function formReady(user: ReturnType<typeof userEvent.setup>) {
  await within(getDialog()).findByRole('option', { name: 'Caja general' })
  await user.selectOptions(within(getDialog()).getByLabelText(/^Cuenta/), ACCOUNT)
  await user.click(within(getDialog()).getByLabelText(/^Monto/))
}

describe('list', () => {
  it('header, menu, indicators, filters and columns from the mockup, without "Sin conexión al backend"', async () => {
    setup('/receivables')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Cuentas por cobrar' })).toBeTruthy()
    expect(screen.getByText('Quién te debe, cuánto y desde cuándo. Registra aquí transferencias, cheques y retenciones.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Cuentas por cobrar' }).getAttribute('href')).toBe('/receivables')
    expect(screen.getByPlaceholderText('Buscar cliente, factura o NCF')).toBeTruthy()
    expect(optionsOf(getSelect('Estado'))).toEqual(['Todos', 'Pendiente', 'Parcial', 'Vencida', 'Pagada'])
    expect(optionsOf(getSelect('Antigüedad'))).toEqual(['Toda la antigüedad', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días'])
    expect(screen.getByLabelText('Cliente')).toBeTruthy()
    expect(screen.queryByLabelText('Filtrar registros')).toBeNull()
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Cliente', 'Documento', 'Vencimiento', 'Monto original', 'Saldo', 'Estado', 'Acciones'])
    expect(await screen.findByText('Mostrando 10 de 13 registros')).toBeTruthy()
    for (const label of ['Saldo pendiente', 'Vencido', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Cobrado en el período']) {
      expect(indicatorValue(label)).toMatch(/^RD\$ /)
    }
    expect(screen.getByText('Vencido', { selector: 'small' }).nextElementSibling?.className).toMatch(/danger/)
    expect(screen.queryByText('Sin conexión al backend')).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('an overdue row says "vencida hace N días" in red, with the NCF below the number', async () => {
    setup('/receivables')
    const row = (await screen.findByText('FAC-900011')).closest('tr') as HTMLElement
    expect(within(row).getByText('B0100090011')).toBeTruthy()
    expect(within(row).getByText(/^vencida hace 130 días$/)).toBeTruthy()
    expect(within(row).getByText('Vencida')).toBeTruthy()
  })

  it('filters in the URL: status, click on a bucket (and another click removes it) and "Incluir pagadas"', async () => {
    const { router, user } = setup('/receivables')
    await screen.findByText('Mostrando 10 de 13 registros')
    await user.selectOptions(getSelect('Estado'), 'Vencida')
    expect(currentSearch(router).get('status')).toBe('OVERDUE')
    expect((screen.getByLabelText(INCLUDE_PAID) as HTMLInputElement).disabled).toBe(true)
    await user.selectOptions(getSelect('Estado'), 'Todos')

    const bucket = screen.getByRole('button', { name: /31–60 días/ })
    await user.click(bucket)
    expect(currentSearch(router).get('aging')).toBe('D31_60')
    expect(bucket.getAttribute('aria-pressed')).toBe('true')
    expect(getSelect('Antigüedad').value).toBe('D31_60')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    await user.click(bucket)
    expect(currentSearch(router).get('aging')).toBeNull()

    await user.click(screen.getByLabelText(INCLUDE_PAID))
    expect(currentSearch(router).get('includePaid')).toBe('true')
    expect(await screen.findByText('Mostrando 10 de 15 registros')).toBeTruthy()
  })

  it('on opening with filters in the URL, it applies them (customer included)', async () => {
    setup('/receivables?customerId=00000000-0000-4000-9000-000100000000&status=PENDING')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    expect(screen.getAllByRole('row').slice(1).every((tr) => within(tr).queryByText('Sarai Rodríguez'))).toBe(true)
    expect(getSelect('Estado').value).toBe('PENDING')
  })

  it('"Ver detalle" leads to the detail page', async () => {
    const { router, user } = setup('/receivables?q=FAC-900001')
    const row = (await screen.findByText('FAC-900001')).closest('tr') as HTMLElement
    await user.click(within(row).getByRole('link', { name: 'Ver detalle' }))
    expect(router.state.location.pathname).toBe(`/receivables/${FIRST}`)
    expect(await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })).toBeTruthy()
  })
})

describe('detail page', () => {
  it('indicators, data, history and link to the invoice (with the real backend)', async () => {
    setup(`/receivables/${PARTIAL}`)
    await screen.findByRole('heading', { name: 'FAC-900003 · Ana Pérez 1' })
    expect(indicatorValue('Total')).toBe('RD$ 11,505.00')
    expect(indicatorValue('Cobrado')).toBe('RD$ 3,835.00')
    expect(indicatorValue('Saldo')).toBe('RD$ 7,670.00')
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

  it('without collections: "Aún no hay cobros registrados"', async () => {
    setup(`/receivables/${FIRST}`)
    expect(await screen.findByText(NO_PAYMENTS)).toBeTruthy()
  })
})

describe('standalone mock', () => {
  it('marks "Datos de prueba" and disables the links to the invoices', async () => {
    vi.stubEnv('VITE_MOCK_RECEIVABLES', 'true')
    const { user } = setup('/receivables?q=FAC-900001')
    const number = await screen.findByText('FAC-900001')
    expect(screen.getByText(MOCK_BADGE)).toBeTruthy()
    expect(number.tagName).toBe('SPAN')
    expect(number.getAttribute('aria-disabled')).toBe('true')
    expect(number.getAttribute('title')).toBe(MOCK_LINK_HINT)
    expect(screen.queryAllByRole('link').some((element) => element.getAttribute('href')?.startsWith('/invoices/'))).toBe(false)
    await user.click(within(number.closest('tr') as HTMLElement).getByRole('link', { name: 'Ver detalle' }))
    const viewInvoice = await screen.findByRole('button', { name: 'Ver factura' }) as HTMLButtonElement
    expect(viewInvoice.disabled).toBe(true)
  })

  it('with the real backend, the number links to the invoice', async () => {
    setup('/receivables?q=FAC-900001')
    expect((await screen.findByRole('link', { name: 'FAC-900001' })).getAttribute('href')).toBe(`/invoices/${FIRST}`)
  })
})

describe('register collection', () => {
  async function openFromDetail(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    const opener = screen.getByRole('button', { name: 'Registrar cobro' })
    await user.click(opener)
    await formReady(user)
    return opener
  }
  const getAmount = () => within(getDialog()).getByLabelText(/^Monto/) as HTMLInputElement
  const getSubmit = () => within(getDialog()).getByRole('button', { name: 'Registrar cobro' }) as HTMLButtonElement

  it('by default the full balance and today; shows the balance after and blocks an amount greater than the balance', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    // With the focus inside, the amount is shown without formatting.
    expect(getAmount().value).toBe('18500.00')
    const date = within(getDialog()).getByLabelText(/^Fecha/) as HTMLInputElement
    expect(date.value).toBe(todayIso())
    expect(date.max).toBe(todayIso())
    expect(date.min).toBe(screen.getByText('Fecha de emisión', { selector: 'dt' }).nextElementSibling?.textContent?.split('/').reverse().join('-'))
    expect(within(getDialog()).getByText(/Saldo después del cobro/).textContent).toBe('Saldo después del cobro: RD$ 0.00')

    await user.clear(getAmount())
    await user.type(getAmount(), '1000.10')
    expect(within(getDialog()).getByText(/Saldo después del cobro/).textContent).toBe('Saldo después del cobro: RD$ 17,499.90')

    await user.clear(getAmount())
    await user.type(getAmount(), '18500.01')
    expect(await within(getDialog()).findByText(AMOUNT_OVER_BALANCE)).toBeTruthy()
    expect(getSubmit().disabled).toBe(true)
    await user.click(within(getDialog()).getByRole('button', { name: 'Saldo completo' }))
    expect(getAmount().value).toBe('18,500.00')
    expect(getSubmit().disabled).toBe(false)
  })

  it('the customer withheld: first the payment with withholding and then only the certificate, without an account', async () => {
    const bodies: Record<string, unknown>[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(apiUrl(`/companies/1/invoices/${FIRST}/payments`), async ({ request }) => { bodies.push(await request.clone().json() as Record<string, unknown>) }))
    await openFromDetail(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '10000')
    await user.click(within(getDialog()).getByLabelText('El cliente retuvo impuestos'))
    await user.type(within(getDialog()).getByLabelText(/^ISR retenido/), '500')
    expect(within(getDialog()).getByText(/Dinero que entra/).textContent).toBe('Dinero que entra: RD$ 9,500.00')
    await user.click(getSubmit())
    await waitFor(() => expect(bodies).toHaveLength(1))
    expect(bodies[0]).toMatchObject({ amount: '10000.00', isrWithheld: '500.00', itbisWithheld: '0.00', method: 'CASH' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    const indicatorValue = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
    await waitFor(() => expect(indicatorValue('ISR retenido')).toBe('RD$ 500.00'))

    await user.click(screen.getByRole('button', { name: 'Registrar cobro' }))
    await formReady(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '300')
    await user.click(within(getDialog()).getByLabelText('El cliente retuvo impuestos'))
    await user.type(within(getDialog()).getByLabelText(/^ITBIS retenido/), '300')
    expect(within(getDialog()).queryByLabelText(/^Método/)).toBeNull()
    expect(within(getDialog()).queryByLabelText(/^Cuenta/)).toBeNull()
    await user.click(getSubmit())
    await waitFor(() => expect(bodies).toHaveLength(2))
    expect(bodies[1]).not.toHaveProperty('method')
    expect(bodies[1]).not.toHaveProperty('account')
    expect(await screen.findByText('Solo retención')).toBeTruthy()
  })

  it("the account is required; it is proposed only if it is the only one of the method's type", async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    const getAccount = () => within(getDialog()).getByLabelText(/^Cuenta/) as HTMLSelectElement
    await user.selectOptions(within(getDialog()).getByLabelText(/^Método/), 'Tarjeta')
    await waitFor(() => expect(getAccount().value).toBe(accountIdOf(1, 'CARDS_RECEIVABLE')))
    await user.selectOptions(within(getDialog()).getByLabelText(/^Método/), 'Cheque')
    await waitFor(() => expect(getAccount().value).toBe(''))
    await user.type(within(getDialog()).getByLabelText(/^Referencia/), 'CHK-1')
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText('Es obligatorio')).toBeTruthy()
    // When switching from check to transfer, the chosen bank is kept.
    await user.selectOptions(getAccount(), 'Banreservas')
    await user.selectOptions(within(getDialog()).getByLabelText(/^Método/), 'Transferencia')
    expect(getAccount().value).toBe(accountIdOf(1, 'BANRESERVAS'))
  })

  it('if the accounts do not load, it warns and allows retrying', async () => {
    let failing = true
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl('/companies/1/money-accounts'), () => (failing ? fail(503) : undefined)))
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    await user.click(screen.getByRole('button', { name: 'Registrar cobro' }))
    expect(await within(getDialog()).findByText(/^No se pudieron cargar las cuentas/)).toBeTruthy()
    failing = false
    await user.click(within(getDialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await within(getDialog()).findByRole('option', { name: 'Caja general' })).toBeTruthy()
  })

  it('with cash it says whether the money will count in the cash count', async () => {
    vi.stubEnv('VITE_FEATURE_CASH', 'true')
    let session: unknown = null
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl('/companies/1/cash-sessions/current'), () => (session ? ok(session) : fail(404))))
    await openFromDetail(user)
    expect(await within(getDialog()).findByText(new RegExp(NO_SHIFT))).toBeTruthy()
    await user.selectOptions(within(getDialog()).getByLabelText(/^Método/), 'Transferencia')
    expect(within(getDialog()).queryByText(new RegExp(NO_SHIFT))).toBeNull()
    cleanup()
    session = { id: 's1', number: 'CAJ-000009', status: 'OPEN', openedAt: new Date().toISOString() }
    const again = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl('/companies/1/cash-sessions/current'), () => ok(session)))
    await openFromDetail(again.user)
    expect(await within(getDialog()).findByText(inShift('CAJ-000009'))).toBeTruthy()
  })

  it('the reference is required with a transfer and not asked for with cash', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    expect(within(getDialog()).queryByLabelText(/^Referencia/)).toBeNull()
    await user.selectOptions(within(getDialog()).getByLabelText(/^Método/), 'Transferencia')
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText('Es obligatoria con transferencia o cheque')).toBeTruthy()
  })

  it('double click: a single collection; after success, toast, closes and refreshes balance and history', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await openFromDetail(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '500')
    await user.dblClick(getSubmit())
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(1)
    expect(screen.queryByRole('dialog')).toBeNull()
    await waitFor(() => expect(indicatorValue('Saldo')).toBe('RD$ 18,000.00'))
    expect(screen.getByText('REC-000007')).toBeTruthy()
    expect(screen.getByText('Usuario de prueba')).toBeTruthy()
  })

  it('409 by version: refetches, warns, keeps the amount and retries with a new key', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '8500.00')
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await user.clear(getAmount())
    await user.type(getAmount(), '100')
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText(CHANGED)).toBeTruthy()
    // The new balance arrives with the re-read; with it (and the new version) the collection goes through.
    expect(await within(getDialog()).findByText('RD$ 10,000.00')).toBeTruthy()
    expect(getAmount().value).toBe('100.00')
    await user.click(getSubmit())
    expect(await screen.findByText('Cobro REC-000008 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).not.toBe(keys[0])
  })

  it('409 with the invoice already paid: closes the modal and warns', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '18500.00')
    await user.click(getSubmit())
    expect(await screen.findByText(ALREADY_PAID)).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it('409: the typed amount is revalidated against the new balance', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '8500.00')
    await user.clear(getAmount())
    await user.type(getAmount(), '15000')
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText(CHANGED)).toBeTruthy()
    expect(await within(getDialog()).findByText(AMOUNT_OVER_BALANCE)).toBeTruthy()
    expect(getSubmit().disabled).toBe(true)
  })

  it('exact POST body: only the contract, with invoiceVersion and null where empty', async () => {
    const bodies: unknown[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, async ({ request }) => { bodies.push(await request.clone().json()) }))
    await openFromDetail(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '500')
    await user.click(getSubmit())
    await screen.findByText('Cobro REC-000007 registrado')
    expect(bodies).toEqual([{ amount: '500.00', paymentDate: todayIso(), method: 'CASH', account: ACCOUNT, reference: null, notes: null, invoiceVersion: expect.any(Number) as number }])
  })

  it('the POST response updates the cached detail without waiting for the refetch, and invalidates the invoice', async () => {
    let invoiceReads = 0
    const { store, user } = setup(`/receivables/${FIRST}`)
    server.use(http.get(apiUrl(`/companies/1/invoices/${FIRST}`), () => { invoiceReads += 1; return ok({ id: FIRST }) }))
    const invoice = store.dispatch(invoicesApi.endpoints.getInvoice.initiate({ companyId: 1, id: FIRST }))
    await waitFor(() => expect(invoiceReads).toBe(1))
    await openFromDetail(user)
    // From here on the detail's re-read does not arrive: what is shown comes from the POST's response.
    server.use(http.get(apiUrl(`/companies/1/receivables/${FIRST}`), () => delay('infinite')))
    await user.clear(getAmount())
    await user.type(getAmount(), '500')
    await user.click(getSubmit())
    await screen.findByText('Cobro REC-000007 registrado')
    await waitFor(() => expect(indicatorValue('Saldo')).toBe('RD$ 18,000.00'))
    expect(indicatorValue('Cobrado')).toBe('RD$ 500.00')
    expect(screen.getByText('REC-000007')).toBeTruthy()
    expect(screen.getByText('Parcial')).toBeTruthy()
    await waitFor(() => expect(invoiceReads).toBe(2))
    invoice.unsubscribe()
  })

  it('504: "Reintentar" repeats the collection with the same Idempotency-Key, without duplicating it', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      if (keys.length === 1) return fail(504)
    }))
    await openFromDetail(user)
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(getDialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
    expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('each opening of the modal uses a new key', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/receivables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await openFromDetail(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '10')
    await user.click(getSubmit())
    await screen.findByText('Cobro REC-000007 registrado')
    await user.click(await screen.findByRole('button', { name: 'Registrar cobro' }))
    await formReady(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '10')
    await user.click(getSubmit())
    await screen.findByText('Cobro REC-000008 registrado')
    expect(new Set(keys).size).toBe(2)
  })

  it('focus: enters on the amount, Escape closes and returns to the button that opened it', async () => {
    const { user } = setup(`/receivables/${FIRST}`)
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    const opener = screen.getByRole('button', { name: 'Registrar cobro' })
    await user.click(opener)
    await within(getDialog()).findByLabelText(/^Monto/)
    expect(document.activeElement).toBe(getAmount())
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(document.activeElement).toBe(opener)
  })

  it('from the list: only on rows with a balance, and the toast at the end', async () => {
    const { user } = setup('/receivables?includePaid=true&page=1')
    await screen.findByText('Mostrando 5 de 15 registros')
    const paidRow = within(screen.getByRole('table')).getAllByText('Pagada')[0].closest('tr') as HTMLElement
    expect(within(paidRow).queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    const row = screen.getByText('FAC-900001').closest('tr') as HTMLElement
    await user.click(within(row).getByRole('button', { name: 'Registrar cobro' }))
    await formReady(user)
    await user.click(getSubmit())
    expect(await screen.findByText('Cobro REC-000007 registrado')).toBeTruthy()
    await waitFor(() => expect(within(screen.getByText('FAC-900001').closest('tr') as HTMLElement).getByText('Pagada')).toBeTruthy())
  })
})

describe('collection reminder', () => {
  const openPaymentDialog = async (user: ReturnType<typeof userEvent.setup>) => {
    await user.click(await screen.findByRole('button', { name: 'Enviar recordatorio' }))
    return within(screen.getByRole('dialog', { name: 'Enviar recordatorio de pago' }))
  }

  it("is sent to the customer's email, says which one and does not allow sending another today", async () => {
    const { user } = setup(`/receivables/${FIRST}`, { permissions: ACCOUNTANT })
    const bodies: unknown[] = []
    server.events.on('request:start', ({ request }) => {
      if (request.url.endsWith('/reminders')) void request.clone().json().then((body) => bodies.push(body))
    })
    const box = await openPaymentDialog(user)
    expect(box.getByText(/FAC-900001 y su saldo de RD\$\s?18,500\.00/)).toBeTruthy()
    await user.click(box.getByLabelText('Incluir todo lo que tiene vencido'))
    await user.click(box.getByRole('button', { name: 'Enviar' }))
    expect(await screen.findByText(/^Recordatorio enviado a .+@/)).toBeTruthy()
    expect(bodies).toEqual([{ includeOverdue: true }])
    server.events.removeAllListeners()
    expect(await screen.findByText('Último recordatorio')).toBeTruthy()
    expect(screen.getByRole<HTMLButtonElement>('button', { name: 'Enviar recordatorio' }).disabled).toBe(true)
  })

  it('a rejection is explained in the dialog', async () => {
    const { user } = setup(`/receivables/${FIRST}`, { permissions: ACCOUNTANT })
    server.use(http.post(apiUrl(`/companies/1/receivables/${FIRST}/reminders`),
      () => fail(400, 'Error de validación', 'customerId: El cliente no tiene correo. Agrégalo en su ficha')))
    const box = await openPaymentDialog(user)
    await user.click(box.getByRole('button', { name: 'Enviar' }))
    expect(await box.findByText('El cliente no tiene correo. Agrégalo en su ficha')).toBeTruthy()
  })

  it('does not appear without permission or on a paid account', async () => {
    setup(`/receivables/${FIRST}`)
    await screen.findByRole('button', { name: 'Registrar cobro' })
    expect(screen.queryByRole('button', { name: 'Enviar recordatorio' })).toBeNull()
    cleanup()
    setup(`/receivables/${idOf(13)}`, { permissions: ACCOUNTANT })
    await screen.findByText('REC-000004')
    expect(screen.queryByRole('button', { name: 'Enviar recordatorio' })).toBeNull()
  })
})

describe('automatic reminders', () => {
  const NAME = 'Recordatorios automáticos'
  const dialogBox = () => within(screen.getByRole('dialog', { name: NAME }))
  const findCheckbox = async (label: string) => await dialogBox().findByLabelText<HTMLInputElement>(label)

  it('the days are chosen, saved and can be turned off', async () => {
    const { user } = setup('/receivables', { permissions: ACCOUNTANT })
    await user.click(await screen.findByRole('button', { name: NAME }))
    expect((await findCheckbox('El día que vence')).checked).toBe(false)
    expect(dialogBox().getByRole<HTMLButtonElement>('button', { name: 'Guardar' }).disabled).toBe(true)
    await user.click(dialogBox().getByLabelText('7 días después'))
    await user.click(dialogBox().getByLabelText('3 días antes de vencer'))
    await user.click(dialogBox().getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText('Recordatorios automáticos guardados')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: NAME }))
    expect((await findCheckbox('3 días antes de vencer')).checked).toBe(true)
    await user.click(dialogBox().getByLabelText('3 días antes de vencer'))
    await user.click(dialogBox().getByLabelText('7 días después'))
    await user.click(dialogBox().getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText('Recordatorios automáticos desactivados')).toBeTruthy()
  })

  it('without the Pro plan it explains it and only allows removing days', async () => {
    const { user } = setup('/receivables', { permissions: ACCOUNTANT })
    server.use(http.get(apiUrl('/companies/1/receivables/reminder-schedule'), () => ok({ days: [7], included: false })))
    await user.click(await screen.findByRole('button', { name: NAME }))
    expect((await findCheckbox('7 días después')).disabled).toBe(false)
    expect(dialogBox().getByLabelText<HTMLInputElement>('El día que vence').disabled).toBe(true)
    expect(dialogBox().getByText('Los recordatorios de cobro por correo son del plan Pro.')).toBeTruthy()
  })

  it('does not appear without RECEIVABLES_MANAGE', async () => {
    setup('/receivables')
    await screen.findByText('Mostrando 10 de 13 registros')
    expect(screen.queryByRole('button', { name: NAME })).toBeNull()
  })
})

describe('permissions', () => {
  it('CASHIER: views and collects', async () => {
    setup(`/receivables/${FIRST}`, { permissions: CASHIER })
    expect(await screen.findByRole('button', { name: 'Registrar cobro' })).toBeTruthy()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it.each([['BILLER', BILLER], ['ACCOUNTANT', ACCOUNTANT], ['VIEWER', VIEWER]])('%s: sees the list and the detail page, but does not collect', async (_role, permissions) => {
    setup('/receivables', { permissions })
    await screen.findByText('Mostrando 10 de 13 registros')
    expect(screen.queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    cleanupAndOpen(`/receivables/${FIRST}`, permissions)
    await screen.findByRole('heading', { name: 'FAC-900001 · Sarai Rodríguez' })
    expect(screen.queryByRole('button', { name: 'Registrar cobro' })).toBeNull()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it('without PAYMENTS_READ: does not see the history, but a notice', async () => {
    setup(`/receivables/${PARTIAL}`, { permissions: ['RECEIVABLES_READ'] })
    expect(await screen.findByText(NO_PAYMENTS_ACCESS)).toBeTruthy()
    expect(screen.queryByText('REC-000001')).toBeNull()
  })

  it('without RECEIVABLES_READ: no menu and "Sin acceso"; with the flag off, "Página no encontrada"', async () => {
    setup('/receivables', { permissions: ['INVOICES_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Cuentas por cobrar' })).toBeNull()
  })

  it('with the flag off, the route does not exist', async () => {
    vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'false')
    setup('/receivables')
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
  })
})

describe('backend contract', () => {
  const LIST_URL = apiUrl('/companies/1/receivables')

  it('includePaid only without status; the filters go to the request', async () => {
    const urls: URL[] = []
    const { user } = setup('/receivables?includePaid=true&aging=D1_30')
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(urls.at(-1)?.searchParams.get('includePaid')).toBe('true')
    expect(urls.at(-1)?.searchParams.get('aging')).toBe('D1_30')
    await user.selectOptions(getSelect('Estado'), 'Pagada')
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('status')).toBe('PAID'))
    expect(urls.at(-1)?.searchParams.has('includePaid')).toBe(false)
    await user.click(screen.getByRole('button', { name: /61–90 días/ }))
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('aging')).toBe('D61_90'))
  })

  it("shows the server's daysOverdue and buckets without recalculating them", async () => {
    const zero = '0.00'
    setup('/receivables')
    server.use(http.get(LIST_URL, () => ok({
      items: [{
        invoiceId: FIRST, invoiceNumber: 'FAC-000777', ncf: 'B0100000777', customerId: 'c1', customerName: 'Cliente Servidor',
        // It is due in the future according to the browser, but the server says 7 days overdue: the server rules.
        issueDate: '2026-01-01', dueDate: '2099-01-01', total: '777.00', credited: '0.00', collected: zero, balance: '777.00',
        paymentStatus: 'PENDING', daysOverdue: 7,
      }],
      page: 0, size: 20, totalElements: 1, totalPages: 1,
      summary: { outstanding: '777.00', overdue: '777.00', current: zero, d1_30: zero, d31_60: zero, d61_90: '777.00', d90Plus: zero, collectedInRange: zero },
    })))
    const row = (await screen.findByText('FAC-000777')).closest('tr') as HTMLElement
    expect(within(row).getByText('vencida hace 7 días')).toBeTruthy()
    expect(indicatorValue('61–90 días')).toBe('RD$ 777.00')
    expect(indicatorValue('1–30 días')).toBe('RD$ 0.00')
  })

  it('404: "No es una cuenta por cobrar", with "Ver factura" if it exists in invoicing', async () => {
    const CASH_INVOICE = '00000000-0000-4000-a000-00000000cafe'
    server.use(http.get(apiUrl(`/companies/1/invoices/${CASH_INVOICE}`), () => ok({ id: CASH_INVOICE })))
    setup(`/receivables/${CASH_INVOICE}`)
    expect(await screen.findByText(NOT_A_RECEIVABLE)).toBeTruthy()
    expect((await screen.findByRole('link', { name: 'Ver factura' })).getAttribute('href')).toBe(`/invoices/${CASH_INVOICE}`)
  })

  it('404 for an id that is not an invoice either: no "Ver factura"', async () => {
    const MISSING = '00000000-0000-4000-a000-00000000dead'
    server.use(http.get(apiUrl(`/companies/1/invoices/${MISSING}`), () => fail(404)))
    setup(`/receivables/${MISSING}`)
    expect(await screen.findByText(NOT_A_RECEIVABLE)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ver factura' })).toBeNull()
  })

  it('without INVOICES_READ the document number does not link', async () => {
    setup('/receivables?q=FAC-900001', { permissions: ['RECEIVABLES_READ', 'PAYMENTS_READ', 'CUSTOMERS_READ'] })
    const number = await screen.findByText('FAC-900001')
    expect(number.closest('a')).toBeNull()
  })

  it('without PAYMENTS_READ, even if payments comes empty, the notice is about permission and not the empty state', async () => {
    setup(`/receivables/${FIRST}`, { permissions: ['RECEIVABLES_READ', 'INVOICES_READ'] })
    expect(await screen.findByText(NO_PAYMENTS_ACCESS)).toBeTruthy()
    expect(screen.queryByText(NO_PAYMENTS)).toBeNull()
  })
})

/** Mounts again on another route with the same permissions (two screens in one test). */
function cleanupAndOpen(entry: string, permissions: string[]) {
  cleanup()
  setup(entry, { permissions })
}

describe('aging by customer', () => {
  const READER = ['RECEIVABLES_READ', 'CUSTOMERS_READ']

  it('from the list to the report: one row per customer and the same totals', async () => {
    const { router, user } = setup('/receivables')
    await screen.findByRole('table')
    await waitFor(() => expect(indicatorValue('Saldo pendiente')).toMatch(/^RD/))
    const outstanding = indicatorValue('Saldo pendiente')
    await user.click(screen.getByRole('link', { name: 'Antigüedad por cliente' }))
    expect(router.state.location.pathname).toBe('/receivables/by-customer')
    await screen.findByText(/^Saldos al /)
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Cliente', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Saldo pendiente', 'Acciones'])
    expect(indicatorValue('Saldo pendiente')).toBe(outstanding)
    const names = screen.getAllByRole('row').slice(1).map((tr) => within(tr).getAllByRole('cell')[0].textContent)
    expect(new Set(names).size).toBe(names.length)
  })

  it('an amount opens the list with that customer and that bucket', async () => {
    const { router, user } = setup('/receivables/by-customer')
    await screen.findByText(/^Saldos al /)
    const amount = screen.getAllByRole('link').find((element) => element.getAttribute('href')?.includes('aging=D31_60')) as HTMLElement
    const text = amount.textContent
    await user.click(amount)
    expect(router.state.location.pathname).toBe('/receivables')
    expect(currentSearch(router).get('customerId')).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Saldo pendiente')).toBe(text))
  })

  it('"Exportar CSV" requires REPORTS_EXPORT and carries the date of the balances', async () => {
    setup('/receivables/by-customer', { permissions: READER })
    await screen.findByText(/^Saldos al /)
    expect(screen.queryByRole('button', { name: 'Exportar CSV' })).toBeNull()
    cleanup()

    const names: string[] = []
    const blobs: Blob[] = []
    Object.assign(URL, { createObjectURL: (blob: Blob) => { blobs.push(blob); return 'blob:x' }, revokeObjectURL: () => undefined })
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

  it('does not open without permission', async () => {
    setup('/receivables/by-customer', { permissions: ['CUSTOMERS_READ'] })
    await waitFor(() => expect(screen.queryByRole('table')).toBeNull())
    expect(screen.queryByRole('heading', { name: 'Antigüedad por cliente' })).toBeNull()
  })
})
