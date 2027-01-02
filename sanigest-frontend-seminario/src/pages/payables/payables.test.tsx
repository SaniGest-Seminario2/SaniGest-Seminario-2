// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { purchasesApi } from '@/apis/purchases/purchasesApi'
import { suppliersApi } from '@/apis/suppliers/suppliersApi'
import { AMOUNT_OVER_BALANCE } from '@/schemas/sharedLedger'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createPayablesHandlers, payableIdOf, resetPayablesMock } from '@/mocks/payables'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { NO_PAYMENTS, NO_TYPE_ACCESS, NOT_A_PAYABLE, INCLUDE_PAID, MOCK_BADGE, MOCK_LINK_HINT, ALREADY_PAID, CHANGED, UNCERTAIN } from '@/constants/payables'

/** Accounts payable screens on the real routes, with the menu and the supplier and accounts payable mocks. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_PAYABLES', 'true')
  // The links to purchases require the purchases module to be active; do not depend on .env.local.
  vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
  vi.stubEnv('VITE_MOCK_PAYABLES', 'false')
  // The Supplier filter uses the real supplier list.
  vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetPayablesMock()
  resetMovementsMock()
  resetSuppliersMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ACCOUNTANT = ['PAYABLES_READ', 'PAYABLES_MANAGE', 'PURCHASES_READ', 'EXPENSES_READ', 'SUPPLIERS_READ']
const PURCHASING_MANAGER = ['PAYABLES_READ', 'PURCHASES_READ', 'SUPPLIERS_READ', 'PRODUCTS_READ']
const VIEWER = ['PAYABLES_READ', 'PURCHASES_READ', 'EXPENSES_READ', 'SUPPLIERS_READ']
const idOf = (index: number) => payableIdOf(1, index)
/** CMP-900001: OfiCentro Dominicana, RD$ 21,450.00 outstanding, due in 20 days, 3 lines. */
const FIRST = idOf(0)
/** CMP-900003: Comercial La Duarte, partial, due today. */
const PARTIAL = idOf(2)
/** CMP-900002: expense of Servicios Técnicos del Este. */
const EXPENSE = idOf(1)
const PAYMENTS_URL = apiUrl(`/companies/1/purchases/${FIRST}/payments`)

function setup(entry: string, { permissions = ACCOUNTANT } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ACCOUNTANT', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createPayablesHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, store, user: userEvent.setup() }
}

/** Another session records a payment directly in the API. */
async function payElsewhere(purchaseId: string, amount: string) {
  const headers = { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }
  const day = await (await fetch(apiUrl(`/companies/1/payables/${purchaseId}`), { headers })).json() as { data: { purchaseVersion: number } }
  const response = await fetch(apiUrl(`/companies/1/purchases/${purchaseId}/payments`), {
    method: 'POST', headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ amount, paymentDate: todayIso(), method: 'CASH', account: ACCOUNT, purchaseVersion: day.data.purchaseVersion }),
  })
  expect(response.status).toBe(201)
}

const getSelect = (label: string) => screen.getByLabelText(label) as HTMLSelectElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((option) => option.text)
const indicatorValue = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const currentSearch = (router: ReturnType<typeof setup>['router']) => new URLSearchParams(router.state.location.search)
const getDialog = () => screen.getByRole('dialog', { name: 'Registrar pago' })
const ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
/** Waits for the form and chooses the account: with two cash accounts, none is suggested. */
async function formReady(user: ReturnType<typeof userEvent.setup>) {
  await within(getDialog()).findByRole('option', { name: 'Caja general' })
  await user.selectOptions(within(getDialog()).getByLabelText(/^Cuenta/), ACCOUNT)
  await user.click(within(getDialog()).getByLabelText(/^Monto/))
}

describe('list', () => {
  it('header, menu, indicators, filters and columns from the mockup, without "Sin conexión al backend"', async () => {
    setup('/payables')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Cuentas por pagar' })).toBeTruthy()
    expect(screen.getByText('A quién le debes, cuánto y cuándo vence. Registra aquí los pagos a proveedores.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Cuentas por pagar' }).getAttribute('href')).toBe('/payables')
    expect(screen.getByPlaceholderText('Buscar proveedor, documento o concepto')).toBeTruthy()
    expect(optionsOf(getSelect('Estado'))).toEqual(['Todos', 'Pendiente', 'Parcial', 'Vencida', 'Pagada'])
    expect(optionsOf(getSelect('Antigüedad'))).toEqual(['Toda la antigüedad', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días'])
    expect(optionsOf(getSelect('Tipo'))).toEqual(['Todos los tipos', 'Compra', 'Gasto', 'Activo'])
    expect(screen.getByLabelText('Proveedor')).toBeTruthy()
    expect(screen.queryByLabelText('Filtrar registros')).toBeNull()
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Proveedor', 'Concepto', 'Vencimiento', 'Monto original', 'Saldo', 'Estado', 'Acciones'])
    expect(await screen.findByText('Mostrando 10 de 13 registros')).toBeTruthy()
    for (const label of ['Saldo pendiente', 'Vencido', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Pagado en el período']) {
      expect(indicatorValue(label)).toMatch(/^RD\$ /)
    }
    expect(screen.getByText('Vencido', { selector: 'small' }).nextElementSibling?.className).toMatch(/danger/)
    expect(screen.queryByText('Sin conexión al backend')).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('concept with "+N", number and supplier invoice below; overdue in red', async () => {
    setup('/payables?q=CMP-900001')
    const first = (await screen.findByText('CMP-900001')).closest('tr') as HTMLElement
    expect(within(first).getByText('Resma de papel bond 8½ × 11 +2')).toBeTruthy()
    expect(within(first).getByText(/F-10234/)).toBeTruthy()
    cleanup()
    setup('/payables?q=CMP-900011')
    const old = (await screen.findByText('CMP-900011')).closest('tr') as HTMLElement
    expect(within(old).getByText(/^vencida hace 130 días$/)).toBeTruthy()
    expect(within(old).getByText('Vencida')).toBeTruthy()
  })

  it('filters in the URL: status, bucket, type and "Incluir pagadas"', async () => {
    const { router, user } = setup('/payables')
    await screen.findByText('Mostrando 10 de 13 registros')
    await user.selectOptions(getSelect('Estado'), 'Vencida')
    expect(currentSearch(router).get('status')).toBe('OVERDUE')
    expect((screen.getByLabelText(INCLUDE_PAID) as HTMLInputElement).disabled).toBe(true)
    await user.selectOptions(getSelect('Estado'), 'Todos')

    const bucket = screen.getByRole('button', { name: /31–60 días/ })
    await user.click(bucket)
    expect(currentSearch(router).get('aging')).toBe('D31_60')
    expect(bucket.getAttribute('aria-pressed')).toBe('true')
    expect(await screen.findByText('Mostrando 2 de 2 registros')).toBeTruthy()
    await user.click(bucket)
    expect(currentSearch(router).get('aging')).toBeNull()

    await user.selectOptions(getSelect('Tipo'), 'Gasto')
    expect(currentSearch(router).get('type')).toBe('EXPENSE')
    expect(await screen.findByText('Mostrando 4 de 4 registros')).toBeTruthy()
    await user.selectOptions(getSelect('Tipo'), 'Todos los tipos')

    await user.click(screen.getByLabelText(INCLUDE_PAID))
    expect(currentSearch(router).get('includePaid')).toBe('true')
    expect(await screen.findByText('Mostrando 10 de 15 registros')).toBeTruthy()
  })

  it('on opening with filters in the URL, it applies them (supplier included)', async () => {
    setup('/payables?supplierId=00000000-0000-4000-8000-000100000000&status=PENDING')
    expect(await screen.findByText('Mostrando 3 de 3 registros')).toBeTruthy()
    expect(screen.getAllByRole('row').slice(1).every((tr) => within(tr).queryByText('OfiCentro Dominicana'))).toBe(true)
  })

  it('"Ver detalle" leads to the detail page', async () => {
    const { router, user } = setup('/payables?q=CMP-900001')
    const row = (await screen.findByText('CMP-900001')).closest('tr') as HTMLElement
    await user.click(within(row).getByRole('link', { name: 'Ver detalle' }))
    expect(router.state.location.pathname).toBe(`/payables/${FIRST}`)
    expect(await screen.findByRole('heading', { name: 'CMP-900001 · OfiCentro Dominicana' })).toBeTruthy()
  })
})

describe('Tipo filter depending on the read permissions', () => {
  it('only PURCHASES_READ: Compra and Activo', async () => {
    setup('/payables', { permissions: PURCHASING_MANAGER })
    await screen.findByRole('table')
    expect(optionsOf(getSelect('Tipo'))).toEqual(['Todos los tipos', 'Compra', 'Activo'])
  })

  it('only EXPENSES_READ: Gasto; an unreadable type in the URL is ignored', async () => {
    const urls: URL[] = []
    setup('/payables?type=PURCHASE', { permissions: ['PAYABLES_READ', 'EXPENSES_READ'] })
    server.use(http.get(apiUrl('/companies/1/payables'), ({ request }) => { urls.push(new URL(request.url)) }))
    await screen.findByRole('table')
    expect(optionsOf(getSelect('Tipo'))).toEqual(['Todos los tipos', 'Gasto'])
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(urls.at(-1)?.searchParams.has('type')).toBe(false)
  })
})

describe('detail page', () => {
  it('indicators, data, history and link to the purchase (with the real backend)', async () => {
    setup(`/payables/${PARTIAL}`)
    await screen.findByRole('heading', { name: 'CMP-900003 · Comercial La Duarte' })
    expect(indicatorValue('Total')).toBe('RD$ 12,200.00')
    expect(indicatorValue('Pagado')).toBe('RD$ 4,066.66')
    expect(indicatorValue('Saldo')).toBe('RD$ 8,133.34')
    expect(screen.getByText('Parcial')).toBeTruthy()
    const definitionOf = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
    expect(definitionOf('Tipo')).toBe('Compra')
    expect(definitionOf('Días de atraso')).toBe('0')
    expect(definitionOf('Factura del proveedor')).toBe('—')
    expect(screen.getByRole('link', { name: 'Ver compra' }).getAttribute('href')).toBe(`/purchases/${PARTIAL}`)
    const history = screen.getByRole('region', { name: 'Historial de pagos' })
    expect(within(history).getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Comprobante', 'Fecha', 'Método', 'Referencia', 'Monto', 'Registrado por'])
    expect(within(history).getByText('PAG-000001')).toBeTruthy()
    expect(within(history).getByText('Transferencia')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/payables')
  })

  it('without payments: "Aún no hay pagos registrados"', async () => {
    setup(`/payables/${FIRST}`)
    expect(await screen.findByText(NO_PAYMENTS)).toBeTruthy()
  })

  it('"Ver compra" requires the type\'s permission: an expense without EXPENSES_READ is disabled', async () => {
    setup(`/payables/${EXPENSE}`, { permissions: PURCHASING_MANAGER })
    await screen.findByRole('heading', { name: /CMP-900002/ })
    expect((screen.getByRole('button', { name: 'Ver compra' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('404: "No es una cuenta por pagar" (cash or draft), with "Ver compra" if it exists in purchases', async () => {
    const CASH = idOf(15)
    server.use(http.get(apiUrl(`/companies/1/purchases/${CASH}`), () => ok({ id: CASH })))
    setup(`/payables/${CASH}`)
    expect(await screen.findByText(NOT_A_PAYABLE)).toBeTruthy()
    expect((await screen.findByRole('link', { name: 'Ver compra' })).getAttribute('href')).toBe(`/purchases/${CASH}`)
  })
})

describe('detail page: errors and nulls', () => {
  it('403 by type: "No tienes acceso a este tipo de registro"', async () => {
    setup(`/payables/${EXPENSE}`, { permissions: PURCHASING_MANAGER })
    server.use(http.get(apiUrl(`/companies/1/payables/${EXPENSE}`), () => fail(403, 'Sin permiso')))
    expect(await screen.findByText(NO_TYPE_ACCESS)).toBeTruthy()
  })

  const definitionOf = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent

  it('null supplier invoice: "—" on the detail page and no line in the list', async () => {
    setup(`/payables/${PARTIAL}`)
    await screen.findByRole('heading', { name: /CMP-900003/ })
    expect(definitionOf('Factura del proveedor')).toBe('—')
    cleanup()
    setup('/payables')
    const row = (await screen.findByText('CMP-900003')).closest('tr') as HTMLElement
    expect(within(row).queryByText(/ · /)).toBeNull()
  })

  it('null NCF: "—" on the detail page', async () => {
    setup(`/payables/${EXPENSE}`)
    await screen.findByRole('heading', { name: /CMP-900002/ })
    expect(definitionOf('NCF')).toBe('—')
  })
})

describe('standalone mock', () => {
  it('marks "Datos de prueba" and disables the links to the purchases', async () => {
    vi.stubEnv('VITE_MOCK_PAYABLES', 'true')
    const { user } = setup('/payables?q=CMP-900001')
    const number = await screen.findByText('CMP-900001')
    expect(screen.getByText(MOCK_BADGE)).toBeTruthy()
    expect(number.tagName).toBe('SPAN')
    expect(number.getAttribute('aria-disabled')).toBe('true')
    expect(number.getAttribute('title')).toBe(MOCK_LINK_HINT)
    expect(screen.queryAllByRole('link').some((element) => element.getAttribute('href')?.startsWith('/purchases/'))).toBe(false)
    await user.click(within(number.closest('tr') as HTMLElement).getByRole('link', { name: 'Ver detalle' }))
    const viewPurchase = await screen.findByRole('button', { name: 'Ver compra' }) as HTMLButtonElement
    expect(viewPurchase.disabled).toBe(true)
    expect(viewPurchase.title).toBe(MOCK_LINK_HINT)
  })

  it('with the real backend, the number links to the purchase', async () => {
    setup('/payables?q=CMP-900001')
    expect((await screen.findByRole('link', { name: 'CMP-900001' })).getAttribute('href')).toBe(`/purchases/${FIRST}`)
  })
})

describe('register payment', () => {
  async function openFromDetail(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByRole('heading', { name: 'CMP-900001 · OfiCentro Dominicana' })
    const opener = screen.getByRole('button', { name: 'Registrar pago' })
    await user.click(opener)
    await formReady(user)
    return opener
  }
  const getAmount = () => within(getDialog()).getByLabelText(/^Monto/) as HTMLInputElement
  const getSubmit = () => within(getDialog()).getByRole('button', { name: 'Registrar pago' }) as HTMLButtonElement

  it('the same modal as the collection: full balance, "Saldo después del pago" and capped at the balance', async () => {
    const { user } = setup(`/payables/${FIRST}`)
    await openFromDetail(user)
    expect(getAmount().value).toBe('21450.00')
    const date = within(getDialog()).getByLabelText(/^Fecha/) as HTMLInputElement
    expect(date.value).toBe(todayIso())
    expect(date.min).toBe(screen.getByText('Fecha del documento', { selector: 'dt' }).nextElementSibling?.textContent?.split('/').reverse().join('-'))
    expect(within(getDialog()).getByText(/Saldo después del pago/).textContent).toBe('Saldo después del pago: RD$ 0.00')
    await user.clear(getAmount())
    await user.type(getAmount(), '21450.01')
    expect(await within(getDialog()).findByText(AMOUNT_OVER_BALANCE)).toBeTruthy()
    expect(getSubmit().disabled).toBe(true)
  })

  it('exact POST body: only the contract, with purchaseVersion and null where empty; toast and cache', async () => {
    const bodies: unknown[] = []
    const { user } = setup(`/payables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, async ({ request }) => { bodies.push(await request.clone().json()) }))
    await openFromDetail(user)
    await user.clear(getAmount())
    await user.type(getAmount(), '500')
    await user.dblClick(getSubmit())
    expect(await screen.findByText('Pago PAG-000007 registrado')).toBeTruthy()
    expect(bodies).toEqual([{ amount: '500.00', paymentDate: todayIso(), method: 'CASH', account: ACCOUNT, reference: null, notes: null, purchaseVersion: 1 }])
    await waitFor(() => expect(indicatorValue('Saldo')).toBe('RD$ 20,950.00'))
    expect(screen.getByText('PAG-000007')).toBeTruthy()
  })

  it('withholds ISR and ITBIS: base proportional to the amount, what the supplier receives and the history', async () => {
    const bodies: Record<string, unknown>[] = []
    const { user } = setup(`/payables/${EXPENSE}`)
    server.use(http.post(apiUrl(`/companies/1/purchases/${EXPENSE}/payments`), async ({ request }) => { bodies.push(await request.clone().json() as Record<string, unknown>) }))
    await screen.findByRole('heading', { name: /CMP-900002/ })
    await user.click(screen.getByRole('button', { name: 'Registrar pago' }))
    await formReady(user)
    await user.click(within(getDialog()).getByLabelText('Retener impuestos al proveedor'))
    const isr = await within(getDialog()).findByLabelText(/^Retención de ISR/) as HTMLSelectElement
    expect(optionsOf(isr)).toContain('Honorarios · 15 %')
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText('Elige qué impuesto se retiene')).toBeTruthy()
    expect(bodies).toHaveLength(0)

    await user.selectOptions(isr, 'Honorarios · 15 %')
    await user.selectOptions(within(getDialog()).getByLabelText(/^Retención de ITBIS/), 'Servicios profesionales o alquiler de equipos · 30 %')
    const getBase = () => within(getDialog()).getByLabelText(/^Servicios sin ITBIS/) as HTMLInputElement
    expect(getBase().value).toBe('7,000.00')
    await user.clear(getAmount())
    await user.type(getAmount(), '4130')
    await waitFor(() => expect(getBase().value).toBe('3,500.00'))
    expect(within(getDialog()).getByText(/El proveedor recibe/).textContent)
      .toBe('ISR retenido: RD$ 525.00 · ITBIS retenido: RD$ 189.00El proveedor recibe: RD$ 3,416.00')
    await user.click(getSubmit())
    expect(await screen.findByText('Pago PAG-000007 registrado')).toBeTruthy()
    expect(bodies[0].amount).toBe('4130.00')
    expect(bodies[0].withholding).toEqual({ isrConcept: 'ISR_FEES', isrBase: '3500.00', itbisConcept: 'ITBIS_PROFESSIONAL', itbisBase: '630.00' })
    await waitFor(() => expect(indicatorValue('ISR retenido')).toBe('RD$ 525.00'))
    expect(indicatorValue('ITBIS retenido')).toBe('RD$ 189.00')
    expect(indicatorValue('Pagado')).toBe('RD$ 4,130.00')
    expect(within(screen.getByRole('region', { name: 'Historial de pagos' })).getByText('RD$ 3,416.00')).toBeTruthy()

    // The second payment cannot change the concept.
    await user.click(screen.getByRole('button', { name: 'Registrar pago' }))
    await formReady(user)
    await user.click(within(getDialog()).getByLabelText('Retener impuestos al proveedor'))
    expect(optionsOf(await within(getDialog()).findByLabelText(/^Retención de ISR/) as HTMLSelectElement)).toEqual(['No retener', 'Honorarios · 15 %'])
  })

  it('on a purchase of goods only withholding ITBIS is offered', async () => {
    const { user } = setup(`/payables/${FIRST}`)
    await openFromDetail(user)
    await user.click(within(getDialog()).getByLabelText('Retener impuestos al proveedor'))
    expect((await within(getDialog()).findByLabelText(/^Retención de ITBIS/) as HTMLSelectElement).disabled).toBe(false)
    // The ISR is explained, without a list that has nothing to choose.
    expect(within(getDialog()).queryByLabelText(/^Retención de ISR/)).toBeNull()
    expect(within(getDialog()).getByText(/el ISR no se retiene sobre bienes/)).toBeTruthy()
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText('Elige qué impuesto se retiene')).toBeTruthy()
  })

  it('the response updates the detail without waiting for the refetch and invalidates the purchase and the supplier', async () => {
    let purchaseReads = 0
    let supplierReads = 0
    const SUPPLIER = '00000000-0000-4000-8000-000100000000'
    const { store, user } = setup(`/payables/${FIRST}`)
    server.use(
      http.get(apiUrl(`/companies/1/purchases/${FIRST}`), () => { purchaseReads += 1; return ok({ id: FIRST }) }),
      http.get(apiUrl(`/companies/1/suppliers/${SUPPLIER}`), () => { supplierReads += 1; return ok({ id: SUPPLIER }) }),
    )
    const purchase = store.dispatch(purchasesApi.endpoints.getPurchase.initiate({ companyId: 1, id: FIRST }))
    const supplier = store.dispatch(suppliersApi.endpoints.getSupplier.initiate({ companyId: 1, id: SUPPLIER }))
    await waitFor(() => expect(purchaseReads).toBe(1))
    await waitFor(() => expect(supplierReads).toBe(1))
    await openFromDetail(user)
    server.use(http.get(apiUrl(`/companies/1/payables/${FIRST}`), () => delay('infinite')))
    await user.clear(getAmount())
    await user.type(getAmount(), '500')
    await user.click(getSubmit())
    await screen.findByText('Pago PAG-000007 registrado')
    await waitFor(() => expect(indicatorValue('Saldo')).toBe('RD$ 20,950.00'))
    expect(indicatorValue('Pagado')).toBe('RD$ 500.00')
    expect(screen.getByText('Parcial')).toBeTruthy()
    await waitFor(() => expect(purchaseReads).toBe(2))
    await waitFor(() => expect(supplierReads).toBe(2))
    purchase.unsubscribe()
    supplier.unsubscribe()
  })

  it('409 by version: refetches, warns and retries with a new key', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/payables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '1450.00')
    server.use(http.post(PAYMENTS_URL, ({ request }) => { keys.push(request.headers.get('Idempotency-Key')) }))
    await user.clear(getAmount())
    await user.type(getAmount(), '100')
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText(CHANGED)).toBeTruthy()
    expect(await within(getDialog()).findByText('RD$ 20,000.00')).toBeTruthy()
    expect(getAmount().value).toBe('100.00')
    await user.click(getSubmit())
    expect(await screen.findByText('Pago PAG-000008 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).not.toBe(keys[0])
  })

  it('409 with the purchase already paid: closes the modal and shows "Esta compra ya está pagada"', async () => {
    const { user } = setup(`/payables/${FIRST}`)
    await openFromDetail(user)
    await payElsewhere(FIRST, '21450.00')
    await user.click(getSubmit())
    expect(await screen.findByText(ALREADY_PAID)).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
  })

  it('504: "Reintentar" repeats the payment with the same Idempotency-Key, without duplicating it', async () => {
    const keys: (string | null)[] = []
    const { user } = setup(`/payables/${FIRST}`)
    server.use(http.post(PAYMENTS_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      if (keys.length === 1) return fail(504)
    }))
    await openFromDetail(user)
    await user.click(getSubmit())
    expect(await within(getDialog()).findByText(UNCERTAIN)).toBeTruthy()
    await user.click(within(getDialog()).getByRole('button', { name: 'Reintentar' }))
    expect(await screen.findByText('Pago PAG-000007 registrado')).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
  })

  it('from the list: only on rows with a balance', async () => {
    const { user } = setup('/payables?includePaid=true&page=1')
    await screen.findByText('Mostrando 5 de 15 registros')
    const paidRow = within(screen.getByRole('table')).getAllByText('Pagada')[0].closest('tr') as HTMLElement
    expect(within(paidRow).queryByRole('button', { name: 'Registrar pago' })).toBeNull()
    const row = screen.getByText('CMP-900001').closest('tr') as HTMLElement
    await user.click(within(row).getByRole('button', { name: 'Registrar pago' }))
    await formReady(user)
    await user.click(getSubmit())
    expect(await screen.findByText('Pago PAG-000007 registrado')).toBeTruthy()
  })
})

describe('permissions', () => {
  it('ACCOUNTANT: views and pays', async () => {
    setup(`/payables/${FIRST}`, { permissions: ACCOUNTANT })
    expect(await screen.findByRole('button', { name: 'Registrar pago' })).toBeTruthy()
  })

  it.each([['PURCHASING_MANAGER', PURCHASING_MANAGER], ['VIEWER', VIEWER]])('%s: sees the list and the detail page, but does not pay', async (_role, permissions) => {
    setup('/payables', { permissions })
    await screen.findByRole('table')
    expect(screen.queryByRole('button', { name: 'Registrar pago' })).toBeNull()
    cleanup()
    setup(`/payables/${FIRST}`, { permissions })
    await screen.findByRole('heading', { name: 'CMP-900001 · OfiCentro Dominicana' })
    expect(screen.queryByRole('button', { name: 'Registrar pago' })).toBeNull()
    expect(screen.getByText(NO_PAYMENTS)).toBeTruthy()
  })

  it('without PAYABLES_READ: no menu and "Sin acceso"', async () => {
    setup('/payables', { permissions: ['PURCHASES_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Cuentas por pagar' })).toBeNull()
  })

  it('with the flag off, the route does not exist', async () => {
    vi.stubEnv('VITE_FEATURE_PAYABLES', 'false')
    setup('/payables')
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
  })
})

describe('aging by supplier', () => {
  const READER = ['PAYABLES_READ', 'PURCHASES_READ', 'EXPENSES_READ', 'SUPPLIERS_READ']

  it('from the list to the report: one row per supplier and the same totals', async () => {
    const { router, user } = setup('/payables')
    await screen.findByRole('table')
    await waitFor(() => expect(indicatorValue('Saldo pendiente')).toMatch(/^RD/))
    const outstanding = indicatorValue('Saldo pendiente')
    await user.click(screen.getByRole('link', { name: 'Antigüedad por proveedor' }))
    expect(router.state.location.pathname).toBe('/payables/by-supplier')
    await screen.findByText(/^Saldos al /)
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Proveedor', 'Por vencer', '1–30 días', '31–60 días', '61–90 días', '+90 días', 'Saldo pendiente', 'Acciones'])
    expect(indicatorValue('Saldo pendiente')).toBe(outstanding)
    const names = screen.getAllByRole('row').slice(1).map((tr) => within(tr).getAllByRole('cell')[0].textContent)
    expect(new Set(names).size).toBe(names.length)
  })

  it('an amount opens the list with that supplier and that bucket', async () => {
    const { router, user } = setup('/payables/by-supplier')
    await screen.findByText(/^Saldos al /)
    const amount = screen.getAllByRole('link').find((element) => element.getAttribute('href')?.includes('aging=D31_60')) as HTMLElement
    const text = amount.textContent
    await user.click(amount)
    expect(router.state.location.pathname).toBe('/payables')
    expect(currentSearch(router).get('supplierId')).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Saldo pendiente')).toBe(text))
  })

  it('"Exportar CSV" requires REPORTS_EXPORT and carries the date of the balances', async () => {
    setup('/payables/by-supplier', { permissions: READER })
    await screen.findByText(/^Saldos al /)
    expect(screen.queryByRole('button', { name: 'Exportar CSV' })).toBeNull()
    cleanup()

    const names: string[] = []
    const blobs: Blob[] = []
    Object.assign(URL, { createObjectURL: (blob: Blob) => { blobs.push(blob); return 'blob:x' }, revokeObjectURL: () => undefined })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) { names.push(this.download) })
    const { user } = setup('/payables/by-supplier', { permissions: [...READER, 'REPORTS_EXPORT'] })
    await screen.findByText(/^Saldos al /)
    await user.click(screen.getByRole('button', { name: 'Exportar CSV' }))
    await waitFor(() => expect(names).toEqual([`antiguedad_por_pagar_${todayIso()}.csv`]))
    const lines = (await blobs[0].text()).split('\r\n')
    expect(lines[0]).toContain('"Proveedor";"Por vencer";"1–30 días"')
    expect(lines.length).toBe(screen.getAllByRole('row').length)
    click.mockRestore()
  })

  it('does not open without permission', async () => {
    setup('/payables/by-supplier', { permissions: ['CUSTOMERS_READ'] })
    await waitFor(() => expect(screen.queryByRole('table')).toBeNull())
    expect(screen.queryByRole('heading', { name: 'Antigüedad por proveedor' })).toBeNull()
  })
})
