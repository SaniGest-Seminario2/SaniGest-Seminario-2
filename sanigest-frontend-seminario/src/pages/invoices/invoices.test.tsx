// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider, type InitialEntry } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, EXEMPT_RATE, exhaustNcfSequence, MOCK_ISSUER, NCF_EXHAUSTED, resetInvoicesMock } from '@/mocks/invoices'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { ONLY_CASH } from '@/services/shared-ledger/cashPayment'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { ALREADY_ISSUED, ADDED_TAXES_LABEL, ISSUE_WARNING, NO_TAX_ID_HINT, PRELIMINARY_NOTE, SERVER_TOTALS_NOTE, SPECIAL_REGIME_HINT, EMPTY_CATALOG, DRAFTS_DONT_COUNT, EMPTY, MOCK_BADGE, RANGE_ERROR, UNCERTAIN } from '@/constants/invoices'
import { NEEDS_CUSTOMERS_AND_PRODUCTS } from '@/hooks/access/invoicesAccess'
import { availableHint, insufficientStock } from '@/services/invoices/stockAvailability'
import { inactiveCustomerNote, inactiveProductNote, TAX_ID_REQUIRED } from '@/schemas/invoices'

/** Invoicing screens on the real routes, with the menu and the customer and product mocks. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetInvoicesMock()
  resetCustomersMock()
  resetProductsMock()
  resetMovementsMock()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

/** Biller (BILLER in company-service). */
const BILLER = ['SALES_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
/** Cashier: reads invoices, does not create them. */
const CASHIER = ['INVOICES_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
const invoicePath = (index: number) => `/invoices/00000000-0000-4000-c000-0001${String(index).padStart(8, '0')}`
const customerId = (index: number) => `00000000-0000-4000-9000-0001${String(index).padStart(8, '0')}`
/** FAC-000001: Sarai Rodríguez, tax credit in cash, 1 × Consultoría administrativa. */
const FIRST = invoicePath(0)
/** FAC-000011: draft of Sarai Rodríguez on credit. */
const DRAFT = invoicePath(10)
const INVOICES_URL = apiUrl('/companies/1/invoices')
const ANGEL = customerId(2)
const JOAN = customerId(1)
const CASH_ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
const PAID = { paymentMethod: 'CASH', paymentAccount: CASH_ACCOUNT }

type Json = Record<string, unknown>

function setup(entry: InitialEntry, { permissions = BILLER } = {}) {
  const writes: { method: string; key: string | null; body: Json }[] = []
  const captureRequest = async ({ request }: { request: Request }) => {
    writes.push({ method: request.method, key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as Json })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'BILLER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(INVOICES_URL, captureRequest),
    http.put(`${INVOICES_URL}/:id`, captureRequest),
    ...createInvoicesHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, writes }
}

/** Another session writes directly to the API. */
async function callApi(method: string, path: string, body?: Json, headers: Record<string, string> = {}) {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', ...headers }, body: body && JSON.stringify(body),
  })
  return { status: response.status, json: await response.json() as { data: unknown } }
}
/** Rewrites the draft from another session, changing `changes`. */
async function editElsewhere(path: string, changes: Json) {
  const day = (await callApi('GET', path)).json.data as Json
  const lines = (day.lines as Json[]).map((line) => ({ productId: line.productId, quantity: line.quantity, unitPrice: line.unitPrice, itbisRate: line.itbisRate }))
  const { status } = await callApi('PUT', path, {
    customerId: day.customerId, receiptType: day.receiptType, paymentCondition: day.paymentCondition, issueDate: day.issueDate,
    dueDate: day.dueDate ?? undefined, status: 'DRAFT', lines, version: day.version, ...changes,
  })
  expect(status).toBe(200)
}

const getSelect = (label: RegExp | string) => screen.getByLabelText(label) as HTMLSelectElement
const getField = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const getButton = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((option) => option.text)
const indicatorValue = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const readDetail = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const totalOf = (label: string) => within(screen.getByLabelText('Totales')).getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const getLine = (count: number) => screen.getByRole('group', { name: `Artículo ${count}` })
const productOf = (count: number) => within(getLine(count)).getByLabelText(/^Producto o servicio/) as HTMLSelectElement

describe('list', () => {
  const rowOf = async (text: string) => (await screen.findByRole('cell', { name: text })).closest('tr') as HTMLElement
  const cellTexts = (row: HTMLElement) => within(row).getAllByRole('cell').slice(0, 5).map((td) => td.textContent)

  it('header, menu, filters, columns and footer from the mockup, without "Sin conexión al backend"', async () => {
    setup('/invoices')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Facturación' })).toBeTruthy()
    expect(screen.getByText('Consulta la información de facturación.')).toBeTruthy()
    expect(screen.getByRole('link', { name: '+ Nueva factura' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Facturación' }).getAttribute('href')).toBe('/invoices')
    expect(screen.getByPlaceholderText('Buscar número, NCF o cliente')).toBeTruthy()
    expect(optionsOf(getSelect('Estado'))).toEqual(['Todos', 'Borrador', 'Pagada', 'Pendiente', 'Parcial'])
    expect(optionsOf(getSelect('Condición'))).toEqual(['Todas las condiciones', 'Contado', 'Crédito'])
    expect(getField('Desde').type).toBe('date')
    expect(getField('Hasta').type).toBe('date')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(['Número', 'Cliente', 'Emisión', 'Total', 'Estado', 'Acciones'])
    expect(await screen.findByText('Mostrando 10 de 12 registros')).toBeTruthy()
    expect(screen.queryByText('Sin conexión al backend')).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('with the mock on it is marked "Datos de prueba"', async () => {
    vi.stubEnv('VITE_MOCK_INVOICES', 'true')
    setup('/invoices')
    await screen.findByRole('table')
    expect(screen.getByText(MOCK_BADGE)).toBeTruthy()
  })

  it('rows with their status (drafts as "Borrador"); "Ver detalle" leads to the detail page', async () => {
    const { router } = setup('/invoices')
    expect(cellTexts(await rowOf('FAC-000011')).at(-1)).toBe('Borrador')
    expect(cellTexts(await rowOf('FAC-000004')).at(-1)).toBe('Parcial')
    // The oldest ones are on the last page.
    await userEvent.click(screen.getByRole('button', { name: 'Siguiente' }))
    expect(cellTexts(await rowOf('FAC-000001'))).toEqual(['FAC-000001', 'Sarai Rodríguez', '02/11/2026', 'RD$ 21,830.00', 'Pagada'])
    expect(cellTexts(await rowOf('FAC-000002')).at(-1)).toBe('Pendiente')
    await userEvent.click(within(await rowOf('FAC-000001')).getByRole('link', { name: 'Ver detalle' }))
    await screen.findByRole('heading', { name: 'FAC-000001 · Sarai Rodríguez' })
    expect(router.state.location.pathname).toBe(FIRST)
  })

  it('filters go to the URL; Desde > Hasta does not query', async () => {
    const { router } = setup('/invoices')
    await screen.findByRole('table')
    await userEvent.selectOptions(getSelect('Estado'), 'Borrador')
    await waitFor(() => expect(screen.getByText('Mostrando 2 de 2 registros')).toBeTruthy())
    expect(router.state.location.search).toBe('?status=DRAFT')
    await userEvent.selectOptions(getSelect('Estado'), 'Todos')
    await userEvent.selectOptions(getSelect('Condición'), 'Crédito')
    await waitFor(() => expect(screen.getByText('Mostrando 6 de 6 registros')).toBeTruthy())
    expect(new URLSearchParams(router.state.location.search).get('paymentCondition')).toBe('CREDIT')
    await userEvent.type(getField('Desde'), '2026-11-20')
    await waitFor(() => expect(new URLSearchParams(router.state.location.search).get('from')).toBe('2026-11-20'))
    await waitFor(() => expect(screen.getByText('Mostrando 3 de 3 registros')).toBeTruthy())
    await userEvent.type(getField('Hasta'), '2026-11-01')
    expect(await screen.findByText(RANGE_ERROR)).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
  })

  it('indicators of the filter (without drafts); with "Borrador" at zero, dimmed and with the note', async () => {
    setup('/invoices')
    await waitFor(() => expect(indicatorValue('Facturas emitidas')).toBe('10'))
    expect(indicatorValue('Facturado')).toMatch(/^RD\$ [\d,]+\.\d{2}$/)
    expect(screen.queryByText(DRAFTS_DONT_COUNT)).toBeNull()
    await userEvent.selectOptions(getSelect('Estado'), 'Borrador')
    expect(await screen.findByText(DRAFTS_DONT_COUNT)).toBeTruthy()
    await waitFor(() => expect(indicatorValue('Facturas emitidas')).toBe('0'))
    expect(indicatorValue('Facturado')).toBe('RD$ 0.00')
    const cards = screen.getByText('Facturado', { selector: 'small' }).closest('[aria-describedby]') as HTMLElement
    expect(cards.getAttribute('aria-describedby')).toBe('borradores-no-suman')
  })

  it('the URL filters are applied on opening; without matches, the empty state', async () => {
    const { router } = setup('/invoices?q=angel&status=PAID')
    await waitFor(() => expect(screen.getByText('Mostrando 2 de 2 registros')).toBeTruthy())
    expect((screen.getByRole('searchbox') as HTMLInputElement).value).toBe('angel')
    expect(getSelect('Estado').value).toBe('PAID')
    await userEvent.clear(screen.getByRole('searchbox'))
    await userEvent.type(screen.getByRole('searchbox'), 'zzz')
    expect(await screen.findByText(EMPTY)).toBeTruthy()
    expect(new URLSearchParams(router.state.location.search).get('q')).toBe('zzz')
  })
})

describe('access', () => {
  it('without VITE_FEATURE_INVOICES the routes do not exist and it is not in the menu', async () => {
    vi.stubEnv('VITE_FEATURE_INVOICES', 'false')
    setup('/invoices')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Facturación' })).toBeNull()
  })

  it('without INVOICES_READ: no access and no menu', async () => {
    setup('/invoices', { permissions: ['COMPANY_READ', 'CUSTOMERS_READ'] })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Facturación' })).toBeNull()
  })

  it('a cashier (only INVOICES_READ) sees the menu and the list, without "+ Nueva factura" or the creation form', async () => {
    setup('/invoices', { permissions: CASHIER })
    await screen.findByRole('table')
    expect(screen.getByRole('link', { name: 'Facturación' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: '+ Nueva factura' })).toBeNull()
    // Without SALES_READ they do not see how much the company invoices.
    expect(screen.queryByText('Facturado')).toBeNull()
    cleanup()
    setup('/invoices/new', { permissions: CASHIER })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
  })

  it.each(['PRODUCTS_READ', 'CUSTOMERS_READ'])('without %s it cannot be created or edited, and the reason is explained', async (missing) => {
    const permissions = BILLER.filter((part) => part !== missing)
    setup('/invoices', { permissions })
    await screen.findByRole('table')
    expect(screen.queryByRole('link', { name: '+ Nueva factura' })).toBeNull()
    expect(screen.getByRole('note').textContent).toBe(NEEDS_CUSTOMERS_AND_PRODUCTS)
    cleanup()
    setup(DRAFT, { permissions })
    await screen.findByRole('heading', { name: 'FAC-000011 · Sarai Rodríguez' })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    expect(screen.getByText(NEEDS_CUSTOMERS_AND_PRODUCTS)).toBeTruthy()
    cleanup()
    setup(`${DRAFT}/edit`, { permissions })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
  })

  it('BILLER creates and edits drafts', async () => {
    setup('/invoices')
    expect(await screen.findByRole('link', { name: '+ Nueva factura' })).toBeTruthy()
    expect(screen.queryByRole('note')).toBeNull()
    cleanup()
    setup(DRAFT)
    expect(await screen.findByRole('link', { name: 'Editar' })).toBeTruthy()
  })

  // Permissions of CompanyRolePermissions: the three read invoices, customers and products, but do not have INVOICES_CREATE.
  it.each([['CASHIER', CASHIER], ['ACCOUNTANT', CASHIER], ['VIEWER', CASHIER]])('%s only reads: no creation form or "Editar", and no note', async (_role, permissions) => {
    setup('/invoices', { permissions })
    await screen.findByRole('table')
    expect(screen.queryByRole('link', { name: '+ Nueva factura' })).toBeNull()
    expect(screen.queryByRole('note')).toBeNull()
    cleanup()
    setup(DRAFT, { permissions })
    await screen.findByRole('heading', { name: 'FAC-000011 · Sarai Rodríguez' })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })
})

describe('form', () => {
  async function openNew(options?: Parameters<typeof setup>[1]) {
    const view = setup({ pathname: '/invoices/new', state: { from: '/invoices' } }, options)
    await screen.findByRole('heading', { name: 'Nueva factura' })
    await waitFor(() => expect(optionsOf(getSelect(/^Cliente/))).toContain('Ángel Manuel Francis Santana'))
    await waitFor(() => expect(optionsOf(productOf(1))).toContain('Consultoría administrativa'))
    return view
  }
  async function chooseCustomer(id: string, search?: string) {
    if (search) {
      await userEvent.type(screen.getByLabelText('Buscar cliente'), search)
      await waitFor(() => expect([...getSelect(/^Cliente/).options].some((option) => option.value === id)).toBe(true))
    }
    await userEvent.selectOptions(getSelect(/^Cliente/), id)
  }
  async function chooseProduct(count: number, name: string) {
    await userEvent.selectOptions(productOf(count), name)
    // The ITBIS comes from the item's record.
    await waitFor(() => expect((within(getLine(count)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement).value).not.toBe(''))
  }
  async function fillMinimal() {
    await chooseCustomer(ANGEL)
    await chooseProduct(1, 'Cartucho de tinta')
    await chooseAccount('Caja general')
  }
  async function chooseAccount(name: string) {
    await waitFor(() => expect(optionsOf(getSelect(/^Cuenta\*?$/))).toContain(name))
    await userEvent.selectOptions(getSelect(/^Cuenta\*?$/), name)
  }

  it('mockup structure: header with chip, fields, today by default, due date disabled', async () => {
    await openNew()
    const heading = screen.getByRole('heading', { level: 2, name: 'Nueva factura' })
    expect(within(heading.parentElement as HTMLElement).getByText('Borrador')).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'Información general' })).toBeTruthy()
    expect(optionsOf(getSelect(/^Tipo de comprobante/))).toEqual(['Consumidor final', 'Crédito fiscal', 'Regímenes especiales', 'Gubernamental'])
    expect(optionsOf(getSelect(/^Condición de pago/))).toEqual(['Contado', 'Crédito'])
    expect(getField(/^Fecha de emisión/).value).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(getField(/^Fecha de vencimiento/).disabled).toBe(true)
    expect(getField(/^Fecha de vencimiento/).value).toBe('')
    expect(screen.getByRole('heading', { name: 'Productos y servicios' })).toBeTruthy()
    expect(optionsOf(within(getLine(1)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement)).toEqual(['18%', '16%', '0%', 'Exento'])
    expect(within(getLine(1)).getByText('Importe antes de impuestos')).toBeTruthy()
    expect(screen.getByLabelText('Totales').getAttribute('aria-live')).toBe('polite')
    for (const label of ['Subtotal bruto', 'Descuento', 'ITBIS', 'Total de la factura']) expect(totalOf(label)).toBe('RD$ 0.00')
    expect(screen.getByText(PRELIMINARY_NOTE)).toBeTruthy()
    expect(screen.queryByText(EMPTY_CATALOG)).toBeNull()
    expect(getButton('Cancelar')).toBeTruthy()
    expect(getButton('Guardar borrador')).toBeTruthy()
    expect(getButton('Emitir factura')).toBeTruthy()
  })

  it('credit: due date required, no earlier than the issue date and proposed from the term; cash clears it', async () => {
    await openNew()
    await userEvent.clear(getField(/^Fecha de emisión/))
    await userEvent.type(getField(/^Fecha de emisión/), '2026-12-15')
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Crédito')
    const due = getField(/^Fecha de vencimiento/)
    expect(due.disabled).toBe(false)
    expect(due.getAttribute('aria-required')).toBe('true')
    expect(due.min).toBe('2026-12-15')
    expect(due.value).toBe('2027-01-14')
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Contado')
    expect(getField(/^Fecha de vencimiento/).value).toBe('')
    expect(getField(/^Fecha de vencimiento/).disabled).toBe(true)
  })

  it('the tax credit receipt is disabled, with its reason, if the customer has no RNC or cédula', async () => {
    await openNew()
    await chooseCustomer(JOAN, 'joan')
    await userEvent.selectOptions(getSelect(/^Tipo de comprobante/), 'Crédito fiscal')
    expect(getSelect(/^Tipo de comprobante/).value).toBe('CREDITO_FISCAL')
    await userEvent.clear(screen.getByLabelText('Buscar cliente'))
    await waitFor(() => expect(optionsOf(getSelect(/^Cliente/))).toContain('Ángel Manuel Francis Santana'))
    await chooseCustomer(ANGEL)
    expect(getSelect(/^Tipo de comprobante/).value).toBe('CONSUMIDOR_FINAL')
    const creditOption = [...getSelect(/^Tipo de comprobante/).options].find((option) => option.value === 'CREDITO_FISCAL')
    expect(creditOption?.disabled).toBe(true)
    expect(screen.getByText(NO_TAX_ID_HINT)).toBeTruthy()
  })

  it("proposes the customer's usual receipt; with special regimes no ITBIS is charged", async () => {
    await openNew()
    server.use(http.get(apiUrl(`/companies/1/customers/${JOAN}`), () => ok({ id: JOAN, fiscalReceiptType: 'SPECIAL_REGIME' })))
    await chooseProduct(1, 'Cartucho de tinta')
    const getItbis = () => within(getLine(1)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement
    await waitFor(() => expect(getItbis().value).toBe('18.00'))
    await chooseCustomer(JOAN, 'joan')
    await waitFor(() => expect(getSelect(/^Tipo de comprobante/).value).toBe('REGIMEN_ESPECIAL'))
    expect(screen.getByText(SPECIAL_REGIME_HINT)).toBeTruthy()
    await waitFor(() => expect(getItbis().value).toBe('0.00'))
    expect(optionsOf(getItbis())).toEqual(['0%', 'Exento'])
    expect(totalOf('ITBIS')).toBe('RD$ 0.00')

    // With another receipt, the line recovers its item's rate.
    await userEvent.selectOptions(getSelect(/^Tipo de comprobante/), 'Gubernamental')
    await waitFor(() => expect(getItbis().value).toBe('18.00'))
  })

  it('only offers the receipts the company issues', async () => {
    const settings = initialCompanySettings(1, 'Empresa 1')
    server.use(http.get(apiUrl('/companies/1/settings'), () => (
      ok({ ...settings, fiscal: { ...settings.fiscal, enabledReceiptTypes: ['B02', 'B15'] } }))))
    await openNew({ permissions: [...BILLER, 'COMPANY_READ'] })
    await waitFor(() => expect(optionsOf(getSelect(/^Tipo de comprobante/))).toEqual(['Consumidor final', 'Gubernamental']))
  })

  it('the product proposes its sale price and its ITBIS; line amounts and totals', async () => {
    await openNew()
    await chooseProduct(1, 'Cartucho de tinta')
    expect((within(getLine(1)).getByLabelText('Precio unitario (RD$)') as HTMLInputElement).value).toBe('1,250.00')
    expect((within(getLine(1)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement).value).toBe('18.00')
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '2')
    await userEvent.clear(within(getLine(1)).getByLabelText('Descuento (%)'))
    await userEvent.type(within(getLine(1)).getByLabelText('Descuento (%)'), '5')
    expect(within(getLine(1)).getByText('Importe antes de impuestos').nextElementSibling?.textContent).toBe('RD$ 2,375.00')
    expect(totalOf('Subtotal bruto')).toBe('RD$ 2,500.00')
    expect(totalOf('Descuento')).toBe('RD$ 125.00')
    expect(totalOf('ITBIS')).toBe('RD$ 427.50')
    expect(totalOf('Total de la factura')).toBe('RD$ 2,802.50')

    // An item exempt in the catalog (taxRate 0.00) is proposed as "Exento".
    await userEvent.click(getButton('+ Agregar artículo'))
    await userEvent.type(within(getLine(2)).getByLabelText('Buscar producto o servicio'), 'mochila esencial')
    await waitFor(() => expect(optionsOf(productOf(2))).toContain('Mochila esencial'))
    await userEvent.selectOptions(productOf(2), 'Mochila esencial')
    await waitFor(() => expect((within(getLine(2)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement).value).toBe('EXEMPT'))
    expect(totalOf('ITBIS')).toBe('RD$ 427.50')
  })

  it('"Guardar borrador" saves without asking; with a double click, a single request, without ncf or dueDate', async () => {
    const { writes, router } = await openNew()
    await fillMinimal()
    await userEvent.dblClick(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes).toHaveLength(1)
    expect(writes[0].key).toMatch(/^[0-9a-f-]{36}$/)
    expect(writes[0].body).toMatchObject({ customerId: ANGEL, status: 'DRAFT', paymentCondition: 'CASH', receiptType: 'CONSUMIDOR_FINAL' })
    expect(writes[0].body).not.toHaveProperty('ncf')
    expect(writes[0].body).not.toHaveProperty('dueDate')
    expect(router.state.location.pathname).toMatch(/^\/invoices\/[0-9a-f-]{36}$/)
    expect(await screen.findByRole('heading', { name: 'FAC-000013 · Ángel Manuel Francis Santana' })).toBeTruthy()
    expect(readDetail('NCF')).toBe('Se asigna al emitir')
    expect(screen.getByText('Este borrador aún no tiene NCF ni genera cuentas por cobrar.')).toBeTruthy()
  })

  it('"Emitir factura" confirms that an NCF will be assigned and issues; the detail page shows the NCF and it is not editable', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.click(getButton('Emitir factura'))
    const dialog = await screen.findByRole('dialog', { name: '¿Emitir la factura?' })
    expect(within(dialog).getByText(ISSUE_WARNING)).toBeTruthy()
    expect(writes).toHaveLength(0)
    await userEvent.dblClick(within(dialog).getByRole('button', { name: 'Emitir factura' }))
    await screen.findByText('Factura guardada')
    expect(writes).toHaveLength(1)
    expect(writes[0].body).toMatchObject({ status: 'ISSUED', ...PAID })
    expect(writes[0].body).not.toHaveProperty('paymentReference')
    await screen.findByRole('heading', { name: 'FAC-000013 · Ángel Manuel Francis Santana' })
    // Final consumer: series B02, next after the 4 issued sample ones.
    expect(readDetail('NCF')).toBe('B0200000005')
    expect(readDetail('Medio de pago')).toBe('Efectivo')
    await waitFor(() => expect(readDetail('Cuenta')).toBe('Caja general'))
    expect(screen.getByText('Pagada', { selector: 'span' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })

  it('income type and tip: they go in the body, add to the total and come back when editing', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    expect(getSelect(/^Tipo de ingreso/).value).toBe('OPERATIONS')
    expect(screen.queryByLabelText(/^Propina legal/)).toBeNull()
    await userEvent.selectOptions(getSelect(/^Tipo de ingreso/), 'Ingresos por arrendamientos')
    await userEvent.click(screen.getByLabelText(ADDED_TAXES_LABEL))
    expect(screen.getByText('El 10 % del importe sin ITBIS son RD$ 125.00.')).toBeTruthy()
    await userEvent.clear(getField(/^Propina legal/))
    await userEvent.type(getField(/^Propina legal/), '125')
    expect(totalOf('Propina legal')).toBe('RD$ 125.00')
    expect(totalOf('Total de la factura')).toBe('RD$ 1,600.00')
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0].body).toMatchObject({ incomeType: 'RENTAL', taxes: { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '125.00' } })
    await screen.findByRole('heading', { name: 'FAC-000013 · Ángel Manuel Francis Santana' })
    expect(readDetail('Tipo de ingreso')).toBe('Ingresos por arrendamientos')
    expect(indicatorValue('Total')).toBe('RD$ 1,600.00')
    await userEvent.click(screen.getByRole('link', { name: 'Editar' }))
    await screen.findByRole('heading', { name: 'Editar factura' })
    expect(getField(/^Propina legal/).value).toContain('125.00')
    expect(totalOf('Total de la factura')).toBe('RD$ 1,600.00')
  })

  it('cash: asks for payment method and account to issue, and the reference with a transfer; a draft may leave them out', async () => {
    const { writes } = await openNew()
    await chooseCustomer(ANGEL)
    await chooseProduct(1, 'Cartucho de tinta')
    await waitFor(() => expect(optionsOf(getSelect(/^Cuenta\*?$/))).toContain('Caja general'))
    // There are two cash accounts and two banks: none is chosen for the user. The card one is the only one.
    expect(getSelect(/^Cuenta\*?$/).value).toBe('')
    await userEvent.selectOptions(getSelect(/^Medio de pago/), 'Tarjeta')
    await waitFor(() => expect(getSelect(/^Cuenta\*?$/).value).toBe(accountIdOf(1, 'CARDS_RECEIVABLE')))
    await userEvent.selectOptions(getSelect(/^Medio de pago/), 'Transferencia')
    await waitFor(() => expect(getSelect(/^Cuenta\*?$/).value).toBe(''))
    await userEvent.click(getButton('Emitir factura'))
    await waitFor(() => expect(getSelect(/^Cuenta\*?$/).getAttribute('aria-invalid')).toBe('true'))
    expect(getField(/^Referencia del pago/).getAttribute('aria-invalid')).toBe('true')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0].body).toMatchObject({ status: 'DRAFT', paymentMethod: 'TRANSFER' })
    expect(writes[0].body).not.toHaveProperty('paymentAccount')
  })

  it('credit: neither shows nor sends the payment method', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Crédito')
    expect(screen.queryByLabelText(/^Medio de pago/)).toBeNull()
    expect(screen.queryByLabelText(/^Cuenta\*?$/)).toBeNull()
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    for (const key of ['paymentMethod', 'paymentAccount', 'paymentReference']) expect(writes[0].body).not.toHaveProperty(key)
  })

  it('does not issue with a future date; a draft does allow it', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.clear(getField(/^Fecha de emisión/))
    await userEvent.type(getField(/^Fecha de emisión/), '2999-01-01')
    await userEvent.click(getButton('Emitir factura'))
    expect(await screen.findByText('No puede ser posterior a hoy')).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0].body.status).toBe('DRAFT')
  })

  it('a tax credit receipt rejected by the server (customer without RNC) is shown in the field', async () => {
    await openNew()
    server.use(http.post(INVOICES_URL, () => fail(400, 'Error de validación', `receiptType: ${TAX_ID_REQUIRED}`)))
    await fillMinimal()
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText(TAX_ID_REQUIRED)).toBeTruthy()
  })

  it('400 for an exhausted NCF sequence: in "Tipo de comprobante" and without retrying', async () => {
    const { writes } = await openNew()
    exhaustNcfSequence(1, 'CONSUMIDOR_FINAL')
    await fillMinimal()
    await userEvent.click(getButton('Emitir factura'))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Emitir factura' }))
    expect(await screen.findByText(NCF_EXHAUSTED)).toBeTruthy()
    expect(getSelect(/^Tipo de comprobante/).getAttribute('aria-invalid')).toBe('true')
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(writes).toHaveLength(1)
  })

  it('400 in a line (`lines[0].quantity`) is shown in its field', async () => {
    await openNew()
    server.use(http.post(INVOICES_URL, () => fail(400, 'Error de validación', 'lines[0].quantity: Excede la existencia')))
    await fillMinimal()
    await userEvent.click(getButton('Guardar borrador'))
    expect(await within(getLine(1)).findByText('Excede la existencia')).toBeTruthy()
  })

  it('stock: shows what is available and marks the out-of-stock products', async () => {
    await openNew()
    await chooseProduct(1, 'Cartucho de tinta')
    expect(await within(getLine(1)).findByText(availableHint('3'))).toBeTruthy()
    expect(optionsOf(productOf(1))).toContain('Computadora portátil (sin existencias)')
  })

  it('stock: issuing more than available is flagged in the quantity, without sending or confirming', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '5')
    expect(await within(getLine(1)).findByText(insufficientStock('3'))).toBeTruthy()

    await userEvent.click(getButton('Emitir factura'))
    await waitFor(() => expect(within(getLine(1)).getByLabelText(/^Cantidad/).getAttribute('aria-invalid')).toBe('true'))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
  })

  it('stock: a company that sells without stock is not stopped', async () => {
    const settings = initialCompanySettings(1, 'Empresa 1')
    server.use(http.get(apiUrl('/companies/1/settings'),
      () => ok({ ...settings, inventory: { ...settings.inventory, allowNegativeStock: true } })))
    await openNew()
    await fillMinimal()
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '5')
    expect(await within(getLine(1)).findByText(availableHint('3'))).toBeTruthy()
    await userEvent.click(getButton('Emitir factura'))
    expect(await screen.findByRole('dialog')).toBeTruthy()
  })

  it('stock: a draft does allow more than available', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '5')
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes).toHaveLength(1)
  })

  it('504: "No sabemos si se guardó", no automatic retry; "Reintentar" uses the same key', async () => {
    const keys: (string | null)[] = []
    const { writes } = await openNew()
    server.use(http.post(INVOICES_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      return keys.length === 1 ? fail(504) : undefined
    }))
    await fillMinimal()
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText(UNCERTAIN)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Revisar el listado' }).getAttribute('href')).toBe('/invoices')
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(keys).toHaveLength(1)
    await userEvent.click(getButton('Reintentar'))
    await screen.findByText('Factura guardada')
    expect(keys).toEqual([keys[0], keys[0]])
    expect(writes).toHaveLength(1)
  })
})

describe('editing drafts', () => {
  const openEdit = async (path: string, options?: Parameters<typeof setup>[1]) => {
    const view = setup(`${path}/edit`, options)
    await screen.findByRole('heading', { name: 'Editar factura' })
    return view
  }

  it("loads the draft with the server's amounts and saves with its version", async () => {
    const { writes } = await openEdit(DRAFT)
    await waitFor(() => expect(productOf(1).selectedOptions[0].text).toBe('Consultoría administrativa'))
    expect(getSelect(/^Cliente/).value).toBe(customerId(0))
    expect(getSelect(/^Tipo de comprobante/).value).toBe('CREDITO_FISCAL')
    expect(getField(/^Fecha de vencimiento/).value).not.toBe('')
    expect(totalOf('Total de la factura')).toBe('RD$ 43,660.00')
    expect(screen.getByText(SERVER_TOTALS_NOTE)).toBeTruthy()
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '3')
    expect(screen.getByText(PRELIMINARY_NOTE)).toBeTruthy()
    expect(totalOf('Total de la factura')).toBe('RD$ 65,490.00')
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0]).toMatchObject({ method: 'PUT', body: { version: 0, status: 'DRAFT' } })
    expect((writes[0].body.lines as Json[])[0].quantity).toBe('3')
    expect(indicatorValue('Total')).toBe('RD$ 65,490.00')
  })

  it('409 by version: notice with "Cargar la versión actual"', async () => {
    await openEdit(DRAFT)
    await editElsewhere(DRAFT, { notes: 'De otra sesión' })
    await userEvent.type(getField('Observaciones'), 'Mío')
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText('Otro usuario modificó este registro mientras lo editabas.')).toBeTruthy()
    await userEvent.click(getButton('Cargar la versión actual'))
    await waitFor(() => expect(getField('Observaciones').value).toBe('De otra sesión'))
  })

  it('409 because another session issued it: it can no longer be edited', async () => {
    await openEdit(DRAFT)
    await editElsewhere(DRAFT, { status: 'ISSUED' })
    await userEvent.type(getField('Observaciones'), 'Mío')
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText(ALREADY_ISSUED)).toBeTruthy()
  })

  it('customer or product no longer active: saved name and a notice to change them', async () => {
    const productId = '00000000-0000-4000-a000-000100000000'
    setup(`${DRAFT}/edit`)
    server.use(
      http.get(apiUrl(`/companies/1/customers/${customerId(0)}`), () => ok({ id: customerId(0), fullName: 'Sarai Rodríguez', status: 'INACTIVE' })),
      http.get(apiUrl(`/companies/1/products/${productId}`), () => fail(404)),
    )
    await screen.findByRole('heading', { name: 'Editar factura' })
    expect(await screen.findByText(inactiveCustomerNote('Sarai Rodríguez'))).toBeTruthy()
    expect(await within(getLine(1)).findByText(inactiveProductNote('Consultoría administrativa'))).toBeTruthy()
    expect(getSelect(/^Cliente/).selectedOptions[0].text).toBe('Sarai Rodríguez')
    // When the customer changes the notice disappears. First it is necessary to wait for the active list: until
    // then the select only has the stored customer.
    await waitFor(() => expect([...getSelect(/^Cliente/).options].some((option) => option.value === ANGEL)).toBe(true))
    await userEvent.selectOptions(getSelect(/^Cliente/), ANGEL)
    expect(screen.queryByText(inactiveCustomerNote('Sarai Rodríguez'))).toBeNull()
  })

  it('an issued invoice does not open the form', async () => {
    setup(`${FIRST}/edit`)
    expect(await screen.findByText(ALREADY_ISSUED)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Guardar borrador' })).toBeNull()
  })
})

describe('detail page', () => {
  it('title, status, indicators, detail, lines, totals and Imprimir', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})
    setup({ pathname: invoicePath(3), state: { from: '/invoices?status=PARTIAL' } })
    expect(await screen.findByRole('heading', { name: 'FAC-000004 · Ana Pérez 1' })).toBeTruthy()
    expect(screen.getByText('Parcial', { selector: 'span' })).toBeTruthy()
    expect(indicatorValue('Total')).toBe('RD$ 11,505.00')
    expect(indicatorValue('Cobrado')).toBe('RD$ 5,752.50')
    expect(indicatorValue('Pendiente')).toBe('RD$ 5,752.50')
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/invoices?status=PARTIAL')
    expect(readDetail('Tipo de comprobante')).toBe('Consumidor final')
    expect(readDetail('NCF')).toBe('B0200000002')
    expect(readDetail('Cliente')).toMatch(/^Ana Pérez 1 · RNC\/Cédula [\d-]+$/)
    expect(readDetail('Condición de pago')).toBe('Crédito')
    expect(readDetail('Fecha de emisión')).toBe('11/11/2026')
    expect(readDetail('Fecha de vencimiento')).toBe('11/12/2026')
    expect(screen.getByRole('cell', { name: 'Licencia SaniGest mensual' })).toBeTruthy()
    expect(totalOf('Total de la factura')).toBe('RD$ 11,505.00')
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    expect(within(screen.getByRole('main')).queryByText(/cobro|anular|nota de crédito/i)).toBeNull()
    await userEvent.click(getButton('Imprimir'))
    expect(print).toHaveBeenCalledOnce()
  })

  it("the printed one carries the issuer saved on issuing and the document type; a draft, the company's data", async () => {
    let asked = 0
    server.use(http.get(apiUrl('/companies/1'), () => {
      asked += 1
      return ok({ id: 1, name: 'Nombre actual', taxId: '00100000008' })
    }))
    const readIssuer = async () => (await screen.findByRole('group', { name: 'Emisor' })).textContent
    setup(FIRST)
    expect(await readIssuer()).toBe(`${MOCK_ISSUER.name}Ferretería Central SRLRNC 131-00000-9`
      + 'Av. Duarte 10, Santiago de los Caballeros, Santiagoventas@central.exampleFactura de Crédito Fiscal')
    expect(readDetail('Vencimiento de la secuencia')).toBe('31/12/2027')
    expect(asked).toBe(0)
    cleanup()
    setup(DRAFT)
    expect(await readIssuer()).toBe('Nombre actualCédula 001-0000000-8')
  })

  it('exempt lines and lines taxed at rate 0 are told apart', async () => {
    setup(invoicePath(6))
    await screen.findByRole('heading', { name: /^FAC-000007/ })
    expect(screen.getByRole('cell', { name: 'Exento · RD$ 0.00' })).toBeTruthy()
    expect(screen.getByRole('cell', { name: '18% · RD$ 315.00' })).toBeTruthy()
    expect(totalOf('Gravado 18%')).toBe('RD$ 1,750.00')
    expect(within(screen.getByLabelText('Totales')).getByText('Exento')).toBeTruthy()
  })

  it('"Editar" only in drafts and with the creation permission', async () => {
    setup(DRAFT)
    await screen.findByRole('heading', { name: 'FAC-000011 · Sarai Rodríguez' })
    expect(readDetail('NCF')).toBe('Se asigna al emitir')
    expect(screen.getByRole('link', { name: 'Editar' }).getAttribute('href')).toBe(`${DRAFT}/edit`)
    cleanup()
    setup(DRAFT, { permissions: CASHIER })
    await screen.findByRole('heading', { name: 'FAC-000011 · Sarai Rodríguez' })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    cleanup()
    setup(FIRST)
    await screen.findByRole('heading', { name: 'FAC-000001 · Sarai Rodríguez' })
    expect(readDetail('NCF')).toBe('B0100000001')
    // Issued before the payment method was requested.
    expect(readDetail('Medio de pago')).toBe('No especificado')
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })
})

describe('simulated API', () => {
  const createBody = (changes: Json = {}): Json => ({
    customerId: JOAN, receiptType: 'CREDITO_FISCAL', paymentCondition: 'CASH', issueDate: '2026-12-20', status: 'ISSUED',
    lines: [{ productId: '00000000-0000-4000-a000-000100000000', quantity: '1', unitPrice: '100.00', itbisRate: '18.00' }],
    ...(changes.paymentCondition === 'CREDIT' ? {} : PAID), ...changes,
  })
  const postRecord = (data: Json, key: string = crypto.randomUUID()) => callApi('POST', '/invoices', data, { 'Idempotency-Key': key })
  beforeEach(() => server.use(...createInvoicesHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 })))

  it('the server assigns the NCF, sequential per series; sending it is a 400', async () => {
    expect((await postRecord(createBody())).json.data).toMatchObject({ ncf: 'B0100000007', paymentStatus: 'PAID', balance: '0.00' })
    expect((await postRecord(createBody({ customerId: ANGEL, receiptType: 'CONSUMIDOR_FINAL' }))).json.data).toMatchObject({ ncf: 'B0200000005' })
    const credit = await postRecord(createBody({ paymentCondition: 'CREDIT', dueDate: '2027-01-19' }))
    expect(credit.json.data).toMatchObject({ ncf: 'B0100000008', paymentStatus: 'PENDING' })
    // Balance = total, calculated with the catalog's price (not with the one the body sends).
    expect((credit.json.data as Json).balance).toBe(((credit.json.data as Json).totals as Json).total)
    expect(await postRecord(createBody({ ncf: 'B0100009999' }))).toMatchObject({ status: 400, json: { data: 'ncf: campo no permitido' } })
  })

  it('issuing with a future date is a 400; allowed in a draft', async () => {
    expect(await postRecord(createBody({ issueDate: '2999-01-01' }))).toMatchObject({ status: 400, json: { data: 'issueDate: No puede ser posterior a hoy' } })
    expect(await postRecord(createBody({ issueDate: '2999-01-01', status: 'DRAFT' }))).toMatchObject({ status: 201 })
  })

  it("the unit price is the catalog's even if the body sends another", async () => {
    const line = (createBody().lines as Json[])[0]
    const created = (await postRecord(createBody({ lines: [{ ...line, unitPrice: '0.01' }] }))).json.data as { lines: { unitPrice: string }[] }
    expect(created.lines[0]?.unitPrice).not.toBe('0.01')
  })

  it('validations: tax credit receipt without RNC, due date with cash, missing key', async () => {
    expect(await postRecord(createBody({ customerId: ANGEL }))).toMatchObject({ status: 400, json: { data: `receiptType: ${TAX_ID_REQUIRED}` } })
    expect(await postRecord(createBody({ dueDate: '2027-01-01' }))).toMatchObject({ status: 400, json: { data: expect.stringContaining('dueDate:') } })
    expect((await callApi('POST', '/invoices', createBody())).status).toBe(400)
  })

  it('exempt requires rate 0; an exhausted sequence is a 400 on receiptType and does not use up an NCF', async () => {
    const exempt = { productId: '00000000-0000-4000-a000-000100000000', quantity: '1', unitPrice: '100.00', itbisRate: '18.00', itbisExempt: true }
    expect(await postRecord(createBody({ lines: [exempt] }))).toMatchObject({ status: 400, json: { data: `lines[0].itbisRate: ${EXEMPT_RATE}` } })
    exhaustNcfSequence(1, 'CREDITO_FISCAL')
    expect(await postRecord(createBody())).toMatchObject({ status: 400, json: { data: `receiptType: ${NCF_EXHAUSTED}` } })
    // Drafts do not consume an NCF: they can still be saved.
    expect((await postRecord(createBody({ status: 'DRAFT' }))).status).toBe(201)
  })

  it('cash without payment method or account is a 400 on issuing; not allowed with credit', async () => {
    const missing = await postRecord(createBody({ paymentMethod: undefined, paymentAccount: undefined }))
    expect(missing).toMatchObject({ status: 400, json: { data: expect.stringContaining('paymentMethod: Es obligatorio') } })
    expect(missing.json.data).toContain('paymentAccount: Es obligatorio')
    expect(await postRecord(createBody({ paymentCondition: 'CREDIT', dueDate: '2027-01-19', paymentMethod: 'CASH' })))
      .toMatchObject({ status: 400, json: { data: `paymentMethod: ${ONLY_CASH}` } })
  })

  it('masked 409: old version and invoice already issued', async () => {
    const created = (await postRecord(createBody({ status: 'DRAFT' }))).json.data as Json
    const putRecord = (changes: Json) => callApi('PUT', `/invoices/${String(created.id)}`, createBody({ status: 'DRAFT', ...changes }))
    expect((await putRecord({ version: 5 })).status).toBe(409)
    expect((await putRecord({ version: 0, status: 'ISSUED' })).status).toBe(200)
    expect((await putRecord({ version: 1 })).status).toBe(409)
  })

  it('idempotency: the same key returns the same invoice without spending another NCF', async () => {
    const key = crypto.randomUUID()
    const first = (await postRecord(createBody(), key)).json.data as Json
    const second = (await postRecord(createBody({ notes: 'otra' }), key)).json.data as Json
    expect(second.id).toBe(first.id)
    expect((await postRecord(createBody())).json.data).toMatchObject({ ncf: 'B0100000008' })
  })
})
