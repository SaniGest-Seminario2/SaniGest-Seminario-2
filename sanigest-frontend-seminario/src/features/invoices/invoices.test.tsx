// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider, type InitialEntry } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { initialCompanySettings } from '@/features/company-settings/support/companySettingsBackend'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, EXEMPT_RATE, exhaustNcfSequence, MOCK_ISSUER, NCF_EXHAUSTED, resetInvoicesMock } from '@/mocks/invoices'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { ONLY_CASH } from '@/features/shared-ledger/model/cashPayment'
import { OUT_OF_STOCK_SUFFIX } from '@/features/products/ProductPicker'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { ALREADY_ISSUED } from './EditInvoicePage'
import { DRAFT_NOTE, NCF_PENDING } from './InvoiceDetailPage'
import { ADDED_TAXES_LABEL, ISSUE_WARNING, NO_TAX_ID_HINT, PRELIMINARY_NOTE, SERVER_TOTALS_NOTE, SPECIAL_REGIME_HINT } from './InvoiceForm'
import { EMPTY_CATALOG } from './SaleLinesFields'
import { DRAFTS_DONT_COUNT, EMPTY, MOCK_BADGE, RANGE_ERROR } from './InvoicesListPage'
import { NEEDS_CUSTOMERS_AND_PRODUCTS } from './model/invoicesAccess'
import { availableHint, insufficientStock } from './model/stock'
import { inactiveCustomerNote, inactiveProductNote, TAX_ID_REQUIRED } from './model/schemas'
import { UNCERTAIN } from './NewInvoicePage'

/** Pantallas de facturación sobre las rutas reales, con el menú y los mocks de clientes y productos. */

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

/** Facturador (BILLER en company-service). */
const BILLER = ['SALES_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
/** Cajero: lee facturas, no las crea. */
const CASHIER = ['INVOICES_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
const invoicePath = (index: number) => `/invoices/00000000-0000-4000-c000-0001${String(index).padStart(8, '0')}`
const customerId = (index: number) => `00000000-0000-4000-9000-0001${String(index).padStart(8, '0')}`
/** FAC-000001: Sarai Rodríguez, crédito fiscal al contado, 1 × Consultoría administrativa. */
const FIRST = invoicePath(0)
/** FAC-000011: borrador de Sarai Rodríguez a crédito. */
const DRAFT = invoicePath(10)
const INVOICES_URL = apiUrl('/companies/1/invoices')
const ANGEL = customerId(2)
const JOAN = customerId(1)
const CASH_ACCOUNT = accountIdOf(1, 'GENERAL_CASH')
const PAID = { paymentMethod: 'CASH', paymentAccount: CASH_ACCOUNT }

type Json = Record<string, unknown>

function setup(entry: InitialEntry, { permissions = BILLER } = {}) {
  const writes: { method: string; key: string | null; body: Json }[] = []
  const capture = async ({ request }: { request: Request }) => {
    writes.push({ method: request.method, key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as Json })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'BILLER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    http.post(INVOICES_URL, capture),
    http.put(`${INVOICES_URL}/:id`, capture),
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

/** Otra sesión escribe directamente en la API. */
async function callApi(method: string, path: string, body?: Json, headers: Record<string, string> = {}) {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', ...headers }, body: body && JSON.stringify(body),
  })
  return { status: response.status, json: await response.json() as { data: unknown } }
}
/** Reescribe el borrador desde otra sesión, cambiando `changes`. */
async function editElsewhere(path: string, changes: Json) {
  const d = (await callApi('GET', path)).json.data as Json
  const lines = (d.lines as Json[]).map((l) => ({ productId: l.productId, quantity: l.quantity, unitPrice: l.unitPrice, itbisRate: l.itbisRate }))
  const { status } = await callApi('PUT', path, {
    customerId: d.customerId, receiptType: d.receiptType, paymentCondition: d.paymentCondition, issueDate: d.issueDate,
    dueDate: d.dueDate ?? undefined, status: 'DRAFT', lines, version: d.version, ...changes,
  })
  expect(status).toBe(200)
}

const select = (label: RegExp | string) => screen.getByLabelText(label) as HTMLSelectElement
const field = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const button = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((o) => o.text)
const indicator = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const detail = (label: string) => screen.getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const totalOf = (label: string) => within(screen.getByLabelText('Totales')).getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const line = (n: number) => screen.getByRole('group', { name: `Artículo ${n}` })
const productOf = (n: number) => within(line(n)).getByLabelText(/^Producto o servicio/) as HTMLSelectElement

describe('listado', () => {
  const rowOf = async (text: string) => (await screen.findByRole('cell', { name: text })).closest('tr') as HTMLElement
  const cells = (row: HTMLElement) => within(row).getAllByRole('cell').slice(0, 5).map((td) => td.textContent)

  it('encabezado, menú, filtros, columnas y pie de la maqueta, sin "Sin conexión al backend"', async () => {
    setup('/invoices')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Facturación' })).toBeTruthy()
    expect(screen.getByText('Consulta la información de facturación.')).toBeTruthy()
    expect(screen.getByRole('link', { name: '+ Nueva factura' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Facturación' }).getAttribute('href')).toBe('/invoices')
    expect(screen.getByPlaceholderText('Buscar número, NCF o cliente')).toBeTruthy()
    expect(optionsOf(select('Estado'))).toEqual(['Todos', 'Borrador', 'Pagada', 'Pendiente', 'Parcial'])
    expect(optionsOf(select('Condición'))).toEqual(['Todas las condiciones', 'Contado', 'Crédito'])
    expect(field('Desde').type).toBe('date')
    expect(field('Hasta').type).toBe('date')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(['Número', 'Cliente', 'Emisión', 'Total', 'Estado', 'Acciones'])
    expect(await screen.findByText('Mostrando 12 de 12 registros')).toBeTruthy()
    expect(screen.queryByText('Sin conexión al backend')).toBeNull()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('con el mock activo se marca "Datos de prueba"', async () => {
    vi.stubEnv('VITE_MOCK_INVOICES', 'true')
    setup('/invoices')
    await screen.findByRole('table')
    expect(screen.getByText(MOCK_BADGE)).toBeTruthy()
  })

  it('filas con su estado (borradores como "Borrador"); "Ver detalle" lleva a la ficha', async () => {
    const { router } = setup('/invoices')
    expect(cells(await rowOf('FAC-000001'))).toEqual(['FAC-000001', 'Sarai Rodríguez', '02/11/2026', 'RD$ 21,830.00', 'Pagada'])
    expect(cells(await rowOf('FAC-000002')).at(-1)).toBe('Pendiente')
    expect(cells(await rowOf('FAC-000004')).at(-1)).toBe('Parcial')
    expect(cells(await rowOf('FAC-000011')).at(-1)).toBe('Borrador')
    await userEvent.click(within(await rowOf('FAC-000001')).getByRole('link', { name: 'Ver detalle' }))
    await screen.findByRole('heading', { name: 'FAC-000001 · Sarai Rodríguez' })
    expect(router.state.location.pathname).toBe(FIRST)
  })

  it('los filtros van a la URL; Desde > Hasta no consulta', async () => {
    const { router } = setup('/invoices')
    await screen.findByRole('table')
    await userEvent.selectOptions(select('Estado'), 'Borrador')
    await waitFor(() => expect(screen.getByText('Mostrando 2 de 2 registros')).toBeTruthy())
    expect(router.state.location.search).toBe('?status=DRAFT')
    await userEvent.selectOptions(select('Estado'), 'Todos')
    await userEvent.selectOptions(select('Condición'), 'Crédito')
    await waitFor(() => expect(screen.getByText('Mostrando 6 de 6 registros')).toBeTruthy())
    expect(new URLSearchParams(router.state.location.search).get('paymentCondition')).toBe('CREDIT')
    await userEvent.type(field('Desde'), '2026-11-20')
    await waitFor(() => expect(new URLSearchParams(router.state.location.search).get('from')).toBe('2026-11-20'))
    await waitFor(() => expect(screen.getByText('Mostrando 3 de 3 registros')).toBeTruthy())
    await userEvent.type(field('Hasta'), '2026-11-01')
    expect(await screen.findByText(RANGE_ERROR)).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
  })

  it('indicadores del filtro (sin borradores); con "Borrador" en cero, atenuados y con la nota', async () => {
    setup('/invoices')
    await waitFor(() => expect(indicator('Facturas emitidas')).toBe('10'))
    expect(indicator('Facturado')).toMatch(/^RD\$ [\d,]+\.\d{2}$/)
    expect(screen.queryByText(DRAFTS_DONT_COUNT)).toBeNull()
    await userEvent.selectOptions(select('Estado'), 'Borrador')
    expect(await screen.findByText(DRAFTS_DONT_COUNT)).toBeTruthy()
    await waitFor(() => expect(indicator('Facturas emitidas')).toBe('0'))
    expect(indicator('Facturado')).toBe('RD$ 0.00')
    const cards = screen.getByText('Facturado', { selector: 'small' }).closest('[aria-describedby]') as HTMLElement
    expect(cards.getAttribute('aria-describedby')).toBe('borradores-no-suman')
  })

  it('los filtros de la URL se aplican al abrir; sin coincidencias, el estado vacío', async () => {
    const { router } = setup('/invoices?q=angel&status=PAID')
    await waitFor(() => expect(screen.getByText('Mostrando 2 de 2 registros')).toBeTruthy())
    expect((screen.getByRole('searchbox') as HTMLInputElement).value).toBe('angel')
    expect(select('Estado').value).toBe('PAID')
    await userEvent.clear(screen.getByRole('searchbox'))
    await userEvent.type(screen.getByRole('searchbox'), 'zzz')
    expect(await screen.findByText(EMPTY)).toBeTruthy()
    expect(new URLSearchParams(router.state.location.search).get('q')).toBe('zzz')
  })
})

describe('acceso', () => {
  it('sin VITE_FEATURE_INVOICES las rutas no existen ni está en el menú', async () => {
    vi.stubEnv('VITE_FEATURE_INVOICES', 'false')
    setup('/invoices')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Facturación' })).toBeNull()
  })

  it('sin INVOICES_READ: sin acceso y sin menú', async () => {
    setup('/invoices', { permissions: ['COMPANY_READ', 'CUSTOMERS_READ'] })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Facturación' })).toBeNull()
  })

  it('un cajero (solo INVOICES_READ) ve el menú y el listado, sin "+ Nueva factura" ni alta', async () => {
    setup('/invoices', { permissions: CASHIER })
    await screen.findByRole('table')
    expect(screen.getByRole('link', { name: 'Facturación' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: '+ Nueva factura' })).toBeNull()
    // Sin SALES_READ no ve cuánto factura la empresa.
    expect(screen.queryByText('Facturado')).toBeNull()
    cleanup()
    setup('/invoices/new', { permissions: CASHIER })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
  })

  it.each(['PRODUCTS_READ', 'CUSTOMERS_READ'])('sin %s no se puede crear ni editar, y se explica por qué', async (missing) => {
    const permissions = BILLER.filter((p) => p !== missing)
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

  it('BILLER crea y edita borradores', async () => {
    setup('/invoices')
    expect(await screen.findByRole('link', { name: '+ Nueva factura' })).toBeTruthy()
    expect(screen.queryByRole('note')).toBeNull()
    cleanup()
    setup(DRAFT)
    expect(await screen.findByRole('link', { name: 'Editar' })).toBeTruthy()
  })

  // Permisos de CompanyRolePermissions: los tres leen facturas, clientes y productos, pero no tienen INVOICES_CREATE.
  it.each([['CASHIER', CASHIER], ['ACCOUNTANT', CASHIER], ['VIEWER', CASHIER]])('%s solo lee: sin alta ni "Editar" y sin nota', async (_role, permissions) => {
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

describe('formulario', () => {
  async function openNew(options?: Parameters<typeof setup>[1]) {
    const view = setup({ pathname: '/invoices/new', state: { from: '/invoices' } }, options)
    await screen.findByRole('heading', { name: 'Nueva factura' })
    await waitFor(() => expect(optionsOf(select(/^Cliente/))).toContain('Ángel Manuel Francis Santana'))
    await waitFor(() => expect(optionsOf(productOf(1))).toContain('Consultoría administrativa'))
    return view
  }
  async function chooseCustomer(id: string, search?: string) {
    if (search) {
      await userEvent.type(screen.getByLabelText('Buscar cliente'), search)
      await waitFor(() => expect([...select(/^Cliente/).options].some((o) => o.value === id)).toBe(true))
    }
    await userEvent.selectOptions(select(/^Cliente/), id)
  }
  async function chooseProduct(n: number, name: string) {
    await userEvent.selectOptions(productOf(n), name)
    // El ITBIS sale de la ficha del artículo.
    await waitFor(() => expect((within(line(n)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement).value).not.toBe(''))
  }
  async function fillMinimal() {
    await chooseCustomer(ANGEL)
    await chooseProduct(1, 'Cartucho de tinta')
    await chooseAccount('Caja general')
  }
  async function chooseAccount(name: string) {
    await waitFor(() => expect(optionsOf(select(/^Cuenta\*?$/))).toContain(name))
    await userEvent.selectOptions(select(/^Cuenta\*?$/), name)
  }

  it('estructura de la maqueta: encabezado con chip, campos, hoy por defecto, vencimiento deshabilitado', async () => {
    await openNew()
    const heading = screen.getByRole('heading', { level: 2, name: 'Nueva factura' })
    expect(within(heading.parentElement as HTMLElement).getByText('Borrador')).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'Información general' })).toBeTruthy()
    expect(optionsOf(select(/^Tipo de comprobante/))).toEqual(['Consumidor final', 'Crédito fiscal', 'Regímenes especiales', 'Gubernamental'])
    expect(optionsOf(select(/^Condición de pago/))).toEqual(['Contado', 'Crédito'])
    expect(field(/^Fecha de emisión/).value).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(field(/^Fecha de vencimiento/).disabled).toBe(true)
    expect(field(/^Fecha de vencimiento/).value).toBe('')
    expect(screen.getByRole('heading', { name: 'Productos y servicios' })).toBeTruthy()
    expect(optionsOf(within(line(1)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement)).toEqual(['18%', '16%', '0%', 'Exento'])
    expect(within(line(1)).getByText('Importe antes de impuestos')).toBeTruthy()
    expect(screen.getByLabelText('Totales').getAttribute('aria-live')).toBe('polite')
    for (const label of ['Subtotal bruto', 'Descuento', 'ITBIS', 'Total de la factura']) expect(totalOf(label)).toBe('RD$ 0.00')
    expect(screen.getByText(PRELIMINARY_NOTE)).toBeTruthy()
    expect(screen.queryByText(EMPTY_CATALOG)).toBeNull()
    expect(button('Cancelar')).toBeTruthy()
    expect(button('Guardar borrador')).toBeTruthy()
    expect(button('Emitir factura')).toBeTruthy()
  })

  it('crédito: vencimiento obligatorio, con mínimo en la emisión y propuesto con el plazo; contado lo vacía', async () => {
    await openNew()
    await userEvent.clear(field(/^Fecha de emisión/))
    await userEvent.type(field(/^Fecha de emisión/), '2026-12-15')
    await userEvent.selectOptions(select(/^Condición de pago/), 'Crédito')
    const due = field(/^Fecha de vencimiento/)
    expect(due.disabled).toBe(false)
    expect(due.getAttribute('aria-required')).toBe('true')
    expect(due.min).toBe('2026-12-15')
    expect(due.value).toBe('2027-01-14')
    await userEvent.selectOptions(select(/^Condición de pago/), 'Contado')
    expect(field(/^Fecha de vencimiento/).value).toBe('')
    expect(field(/^Fecha de vencimiento/).disabled).toBe(true)
  })

  it('crédito fiscal se deshabilita, con su motivo, si el cliente no tiene RNC ni cédula', async () => {
    await openNew()
    await chooseCustomer(JOAN, 'joan')
    await userEvent.selectOptions(select(/^Tipo de comprobante/), 'Crédito fiscal')
    expect(select(/^Tipo de comprobante/).value).toBe('CREDITO_FISCAL')
    await userEvent.clear(screen.getByLabelText('Buscar cliente'))
    await waitFor(() => expect(optionsOf(select(/^Cliente/))).toContain('Ángel Manuel Francis Santana'))
    await chooseCustomer(ANGEL)
    expect(select(/^Tipo de comprobante/).value).toBe('CONSUMIDOR_FINAL')
    const creditOption = [...select(/^Tipo de comprobante/).options].find((o) => o.value === 'CREDITO_FISCAL')
    expect(creditOption?.disabled).toBe(true)
    expect(screen.getByText(NO_TAX_ID_HINT)).toBeTruthy()
  })

  it('propone el comprobante habitual del cliente; con regímenes especiales no se cobra ITBIS', async () => {
    await openNew()
    server.use(http.get(apiUrl(`/companies/1/customers/${JOAN}`), () => ok({ id: JOAN, fiscalReceiptType: 'SPECIAL_REGIME' })))
    await chooseProduct(1, 'Cartucho de tinta')
    const itbis = () => within(line(1)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement
    await waitFor(() => expect(itbis().value).toBe('18.00'))
    await chooseCustomer(JOAN, 'joan')
    await waitFor(() => expect(select(/^Tipo de comprobante/).value).toBe('REGIMEN_ESPECIAL'))
    expect(screen.getByText(SPECIAL_REGIME_HINT)).toBeTruthy()
    await waitFor(() => expect(itbis().value).toBe('0.00'))
    expect(optionsOf(itbis())).toEqual(['0%', 'Exento'])
    expect(totalOf('ITBIS')).toBe('RD$ 0.00')

    // Con otro comprobante, la línea recupera la tasa de su artículo.
    await userEvent.selectOptions(select(/^Tipo de comprobante/), 'Gubernamental')
    await waitFor(() => expect(itbis().value).toBe('18.00'))
  })

  it('solo ofrece los comprobantes que la empresa emite', async () => {
    const settings = initialCompanySettings(1, 'Empresa 1')
    server.use(http.get(apiUrl('/companies/1/settings'), () => (
      ok({ ...settings, fiscal: { ...settings.fiscal, enabledReceiptTypes: ['B02', 'B15'] } }))))
    await openNew({ permissions: [...BILLER, 'COMPANY_SETTINGS_READ'] })
    await waitFor(() => expect(optionsOf(select(/^Tipo de comprobante/))).toEqual(['Consumidor final', 'Gubernamental']))
  })

  it('el producto propone su precio de venta y su ITBIS; importes de la línea y totales', async () => {
    await openNew()
    await chooseProduct(1, 'Cartucho de tinta')
    expect((within(line(1)).getByLabelText('Precio unitario (RD$)') as HTMLInputElement).value).toBe('1,250.00')
    expect((within(line(1)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement).value).toBe('18.00')
    await userEvent.clear(within(line(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(line(1)).getByLabelText(/^Cantidad/), '2')
    await userEvent.clear(within(line(1)).getByLabelText('Descuento (%)'))
    await userEvent.type(within(line(1)).getByLabelText('Descuento (%)'), '5')
    expect(within(line(1)).getByText('Importe antes de impuestos').nextElementSibling?.textContent).toBe('RD$ 2,375.00')
    expect(totalOf('Subtotal bruto')).toBe('RD$ 2,500.00')
    expect(totalOf('Descuento')).toBe('RD$ 125.00')
    expect(totalOf('ITBIS')).toBe('RD$ 427.50')
    expect(totalOf('Total de la factura')).toBe('RD$ 2,802.50')

    // Un artículo exento en el catálogo (taxRate 0.00) se propone como "Exento".
    await userEvent.click(button('+ Agregar artículo'))
    await userEvent.type(within(line(2)).getByLabelText('Buscar producto o servicio'), 'mochila esencial')
    await waitFor(() => expect(optionsOf(productOf(2))).toContain('Mochila esencial'))
    await userEvent.selectOptions(productOf(2), 'Mochila esencial')
    await waitFor(() => expect((within(line(2)).getByLabelText(/^ITBIS\*?$/) as HTMLSelectElement).value).toBe('EXEMPT'))
    expect(totalOf('ITBIS')).toBe('RD$ 427.50')
  })

  it('"Guardar borrador" guarda sin preguntar; con doble clic, una sola petición, sin ncf ni dueDate', async () => {
    const { writes, router } = await openNew()
    await fillMinimal()
    await userEvent.dblClick(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes).toHaveLength(1)
    expect(writes[0].key).toMatch(/^[0-9a-f-]{36}$/)
    expect(writes[0].body).toMatchObject({ customerId: ANGEL, status: 'DRAFT', paymentCondition: 'CASH', receiptType: 'CONSUMIDOR_FINAL' })
    expect(writes[0].body).not.toHaveProperty('ncf')
    expect(writes[0].body).not.toHaveProperty('dueDate')
    expect(router.state.location.pathname).toMatch(/^\/invoices\/[0-9a-f-]{36}$/)
    expect(await screen.findByRole('heading', { name: 'FAC-000013 · Ángel Manuel Francis Santana' })).toBeTruthy()
    expect(detail('NCF')).toBe(NCF_PENDING)
    expect(screen.getByText(DRAFT_NOTE)).toBeTruthy()
  })

  it('"Emitir factura" confirma que se asignará un NCF y emite; la ficha muestra el NCF y no se edita', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.click(button('Emitir factura'))
    const dialog = await screen.findByRole('dialog', { name: '¿Emitir la factura?' })
    expect(within(dialog).getByText(ISSUE_WARNING)).toBeTruthy()
    expect(writes).toHaveLength(0)
    await userEvent.dblClick(within(dialog).getByRole('button', { name: 'Emitir factura' }))
    await screen.findByText('Factura guardada')
    expect(writes).toHaveLength(1)
    expect(writes[0].body).toMatchObject({ status: 'ISSUED', ...PAID })
    expect(writes[0].body).not.toHaveProperty('paymentReference')
    await screen.findByRole('heading', { name: 'FAC-000013 · Ángel Manuel Francis Santana' })
    // Consumidor final: serie B02, siguiente a las 4 de ejemplo emitidas.
    expect(detail('NCF')).toBe('B0200000005')
    expect(detail('Medio de pago')).toBe('Efectivo')
    await waitFor(() => expect(detail('Cuenta')).toBe('Caja general'))
    expect(screen.getByText('Pagada', { selector: 'span' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })

  it('tipo de ingreso y propina: van en el cuerpo, suman al total y vuelven al editar', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    expect(select(/^Tipo de ingreso/).value).toBe('OPERATIONS')
    expect(screen.queryByLabelText(/^Propina legal/)).toBeNull()
    await userEvent.selectOptions(select(/^Tipo de ingreso/), 'Ingresos por arrendamientos')
    await userEvent.click(screen.getByLabelText(ADDED_TAXES_LABEL))
    expect(screen.getByText('El 10 % del importe sin ITBIS son RD$ 125.00.')).toBeTruthy()
    await userEvent.clear(field(/^Propina legal/))
    await userEvent.type(field(/^Propina legal/), '125')
    expect(totalOf('Propina legal')).toBe('RD$ 125.00')
    expect(totalOf('Total de la factura')).toBe('RD$ 1,600.00')
    await userEvent.click(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0].body).toMatchObject({ incomeType: 'RENTAL', taxes: { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '125.00' } })
    await screen.findByRole('heading', { name: 'FAC-000013 · Ángel Manuel Francis Santana' })
    expect(detail('Tipo de ingreso')).toBe('Ingresos por arrendamientos')
    expect(indicator('Total')).toBe('RD$ 1,600.00')
    await userEvent.click(screen.getByRole('link', { name: 'Editar' }))
    await screen.findByRole('heading', { name: 'Editar factura' })
    expect(field(/^Propina legal/).value).toContain('125.00')
    expect(totalOf('Total de la factura')).toBe('RD$ 1,600.00')
  })

  it('contado: pide medio y cuenta para emitir, y la referencia con transferencia; un borrador puede dejarlos', async () => {
    const { writes } = await openNew()
    await chooseCustomer(ANGEL)
    await chooseProduct(1, 'Cartucho de tinta')
    await waitFor(() => expect(optionsOf(select(/^Cuenta\*?$/))).toContain('Caja general'))
    // Hay dos cajas y dos bancos: no se elige por el usuario. La de tarjetas es única.
    expect(select(/^Cuenta\*?$/).value).toBe('')
    await userEvent.selectOptions(select(/^Medio de pago/), 'Tarjeta')
    await waitFor(() => expect(select(/^Cuenta\*?$/).value).toBe(accountIdOf(1, 'CARDS_RECEIVABLE')))
    await userEvent.selectOptions(select(/^Medio de pago/), 'Transferencia')
    await waitFor(() => expect(select(/^Cuenta\*?$/).value).toBe(''))
    await userEvent.click(button('Emitir factura'))
    await waitFor(() => expect(select(/^Cuenta\*?$/).getAttribute('aria-invalid')).toBe('true'))
    expect(field(/^Referencia del pago/).getAttribute('aria-invalid')).toBe('true')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
    await userEvent.click(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0].body).toMatchObject({ status: 'DRAFT', paymentMethod: 'TRANSFER' })
    expect(writes[0].body).not.toHaveProperty('paymentAccount')
  })

  it('crédito: no muestra ni envía el medio de pago', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.selectOptions(select(/^Condición de pago/), 'Crédito')
    expect(screen.queryByLabelText(/^Medio de pago/)).toBeNull()
    expect(screen.queryByLabelText(/^Cuenta\*?$/)).toBeNull()
    await userEvent.click(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    for (const key of ['paymentMethod', 'paymentAccount', 'paymentReference']) expect(writes[0].body).not.toHaveProperty(key)
  })

  it('no emite con fecha futura; un borrador sí la admite', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.clear(field(/^Fecha de emisión/))
    await userEvent.type(field(/^Fecha de emisión/), '2999-01-01')
    await userEvent.click(button('Emitir factura'))
    expect(await screen.findByText('No puede ser posterior a hoy')).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
    await userEvent.click(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0].body.status).toBe('DRAFT')
  })

  it('crédito fiscal rechazado por el servidor (cliente sin RNC) se muestra en el campo', async () => {
    await openNew()
    server.use(http.post(INVOICES_URL, () => fail(400, 'Error de validación', `receiptType: ${TAX_ID_REQUIRED}`)))
    await fillMinimal()
    await userEvent.click(button('Guardar borrador'))
    expect(await screen.findByText(TAX_ID_REQUIRED)).toBeTruthy()
  })

  it('400 de secuencia de NCF agotada: en "Tipo de comprobante" y sin reintentar', async () => {
    const { writes } = await openNew()
    exhaustNcfSequence(1, 'CONSUMIDOR_FINAL')
    await fillMinimal()
    await userEvent.click(button('Emitir factura'))
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Emitir factura' }))
    expect(await screen.findByText(NCF_EXHAUSTED)).toBeTruthy()
    expect(select(/^Tipo de comprobante/).getAttribute('aria-invalid')).toBe('true')
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(writes).toHaveLength(1)
  })

  it('400 en una línea (`lines[0].quantity`) se muestra en su campo', async () => {
    await openNew()
    server.use(http.post(INVOICES_URL, () => fail(400, 'Error de validación', 'lines[0].quantity: Excede la existencia')))
    await fillMinimal()
    await userEvent.click(button('Guardar borrador'))
    expect(await within(line(1)).findByText('Excede la existencia')).toBeTruthy()
  })

  it('existencias: muestra lo disponible y marca los productos sin existencias', async () => {
    await openNew()
    await chooseProduct(1, 'Cartucho de tinta')
    expect(await within(line(1)).findByText(availableHint('3'))).toBeTruthy()
    expect(optionsOf(productOf(1))).toContain(`Computadora portátil${OUT_OF_STOCK_SUFFIX}`)
  })

  it('existencias: emitir más de lo disponible se avisa en la cantidad, sin enviar ni confirmar', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.clear(within(line(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(line(1)).getByLabelText(/^Cantidad/), '5')
    expect(await within(line(1)).findByText(insufficientStock('3'))).toBeTruthy()

    await userEvent.click(button('Emitir factura'))
    await waitFor(() => expect(within(line(1)).getByLabelText(/^Cantidad/).getAttribute('aria-invalid')).toBe('true'))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
  })

  it('existencias: un borrador sí admite más de lo disponible', async () => {
    const { writes } = await openNew()
    await fillMinimal()
    await userEvent.clear(within(line(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(line(1)).getByLabelText(/^Cantidad/), '5')
    await userEvent.click(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes).toHaveLength(1)
  })

  it('504: "No sabemos si se guardó", sin reintento automático; "Reintentar" usa la misma clave', async () => {
    const keys: (string | null)[] = []
    const { writes } = await openNew()
    server.use(http.post(INVOICES_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      return keys.length === 1 ? fail(504) : undefined
    }))
    await fillMinimal()
    await userEvent.click(button('Guardar borrador'))
    expect(await screen.findByText(UNCERTAIN)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Revisar el listado' }).getAttribute('href')).toBe('/invoices')
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(keys).toHaveLength(1)
    await userEvent.click(button('Reintentar'))
    await screen.findByText('Factura guardada')
    expect(keys).toEqual([keys[0], keys[0]])
    expect(writes).toHaveLength(1)
  })
})

describe('edición de borradores', () => {
  const openEdit = async (path: string, options?: Parameters<typeof setup>[1]) => {
    const view = setup(`${path}/edit`, options)
    await screen.findByRole('heading', { name: 'Editar factura' })
    return view
  }

  it('carga el borrador con los importes del servidor y guarda con su versión', async () => {
    const { writes } = await openEdit(DRAFT)
    await waitFor(() => expect(productOf(1).selectedOptions[0].text).toBe('Consultoría administrativa'))
    expect(select(/^Cliente/).value).toBe(customerId(0))
    expect(select(/^Tipo de comprobante/).value).toBe('CREDITO_FISCAL')
    expect(field(/^Fecha de vencimiento/).value).not.toBe('')
    expect(totalOf('Total de la factura')).toBe('RD$ 43,660.00')
    expect(screen.getByText(SERVER_TOTALS_NOTE)).toBeTruthy()
    await userEvent.clear(within(line(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(line(1)).getByLabelText(/^Cantidad/), '3')
    expect(screen.getByText(PRELIMINARY_NOTE)).toBeTruthy()
    expect(totalOf('Total de la factura')).toBe('RD$ 65,490.00')
    await userEvent.click(button('Guardar borrador'))
    await screen.findByText('Factura guardada')
    expect(writes[0]).toMatchObject({ method: 'PUT', body: { version: 0, status: 'DRAFT' } })
    expect((writes[0].body.lines as Json[])[0].quantity).toBe('3')
    expect(indicator('Total')).toBe('RD$ 65,490.00')
  })

  it('409 por versión: aviso con "Cargar la versión actual"', async () => {
    await openEdit(DRAFT)
    await editElsewhere(DRAFT, { notes: 'De otra sesión' })
    await userEvent.type(field('Observaciones'), 'Mío')
    await userEvent.click(button('Guardar borrador'))
    expect(await screen.findByText('Otro usuario modificó este registro mientras lo editabas.')).toBeTruthy()
    await userEvent.click(button('Cargar la versión actual'))
    await waitFor(() => expect(field('Observaciones').value).toBe('De otra sesión'))
  })

  it('409 porque otra sesión la emitió: ya no se puede editar', async () => {
    await openEdit(DRAFT)
    await editElsewhere(DRAFT, { status: 'ISSUED' })
    await userEvent.type(field('Observaciones'), 'Mío')
    await userEvent.click(button('Guardar borrador'))
    expect(await screen.findByText(ALREADY_ISSUED)).toBeTruthy()
  })

  it('cliente o producto que ya no están activos: nombre guardado y aviso para cambiarlos', async () => {
    const productId = '00000000-0000-4000-a000-000100000000'
    setup(`${DRAFT}/edit`)
    server.use(
      http.get(apiUrl(`/companies/1/customers/${customerId(0)}`), () => ok({ id: customerId(0), fullName: 'Sarai Rodríguez', status: 'INACTIVE' })),
      http.get(apiUrl(`/companies/1/products/${productId}`), () => fail(404)),
    )
    await screen.findByRole('heading', { name: 'Editar factura' })
    expect(await screen.findByText(inactiveCustomerNote('Sarai Rodríguez'))).toBeTruthy()
    expect(await within(line(1)).findByText(inactiveProductNote('Consultoría administrativa'))).toBeTruthy()
    expect(select(/^Cliente/).selectedOptions[0].text).toBe('Sarai Rodríguez')
    // Al cambiar de cliente el aviso desaparece. Antes hay que esperar a la lista de activos: hasta entonces el
    // select solo tiene el cliente guardado.
    await waitFor(() => expect([...select(/^Cliente/).options].some((o) => o.value === ANGEL)).toBe(true))
    await userEvent.selectOptions(select(/^Cliente/), ANGEL)
    expect(screen.queryByText(inactiveCustomerNote('Sarai Rodríguez'))).toBeNull()
  })

  it('una factura emitida no abre el formulario', async () => {
    setup(`${FIRST}/edit`)
    expect(await screen.findByText(ALREADY_ISSUED)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Guardar borrador' })).toBeNull()
  })
})

describe('ficha', () => {
  it('título, estado, indicadores, detalle, líneas, totales e Imprimir', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})
    setup({ pathname: invoicePath(3), state: { from: '/invoices?status=PARTIAL' } })
    expect(await screen.findByRole('heading', { name: 'FAC-000004 · Ana Pérez 1' })).toBeTruthy()
    expect(screen.getByText('Parcial', { selector: 'span' })).toBeTruthy()
    expect(indicator('Total')).toBe('RD$ 11,505.00')
    expect(indicator('Cobrado')).toBe('RD$ 5,752.50')
    expect(indicator('Pendiente')).toBe('RD$ 5,752.50')
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/invoices?status=PARTIAL')
    expect(detail('Tipo de comprobante')).toBe('Consumidor final')
    expect(detail('NCF')).toBe('B0200000002')
    expect(detail('Cliente')).toMatch(/^Ana Pérez 1 · RNC\/Cédula [\d-]+$/)
    expect(detail('Condición de pago')).toBe('Crédito')
    expect(detail('Fecha de emisión')).toBe('11/11/2026')
    expect(detail('Fecha de vencimiento')).toBe('11/12/2026')
    expect(screen.getByRole('cell', { name: 'Licencia SaniGest mensual' })).toBeTruthy()
    expect(totalOf('Total de la factura')).toBe('RD$ 11,505.00')
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    expect(within(screen.getByRole('main')).queryByText(/cobro|anular|nota de crédito/i)).toBeNull()
    await userEvent.click(button('Imprimir'))
    expect(print).toHaveBeenCalledOnce()
  })

  it('la impresa lleva el emisor guardado al emitir y el tipo de documento; un borrador, los datos de la empresa', async () => {
    let asked = 0
    server.use(http.get(apiUrl('/companies/1'), () => {
      asked += 1
      return ok({ id: 1, name: 'Nombre actual', taxId: '00100000008' })
    }))
    const issuer = async () => (await screen.findByRole('group', { name: 'Emisor' })).textContent
    setup(FIRST)
    expect(await issuer()).toBe(`${MOCK_ISSUER.name}Ferretería Central SRLRNC 131-00000-9`
      + 'Av. Duarte 10, Santiago de los Caballeros, Santiagoventas@central.exampleFactura de Crédito Fiscal')
    expect(detail('Vencimiento de la secuencia')).toBe('31/12/2027')
    expect(asked).toBe(0)
    cleanup()
    setup(DRAFT)
    expect(await issuer()).toBe('Nombre actualCédula 001-0000000-8')
  })

  it('líneas exentas y gravadas a tasa 0 se distinguen', async () => {
    setup(invoicePath(6))
    await screen.findByRole('heading', { name: /^FAC-000007/ })
    expect(screen.getByRole('cell', { name: 'Exento · RD$ 0.00' })).toBeTruthy()
    expect(screen.getByRole('cell', { name: '18% · RD$ 315.00' })).toBeTruthy()
    expect(totalOf('Gravado 18%')).toBe('RD$ 1,750.00')
    expect(within(screen.getByLabelText('Totales')).getByText('Exento')).toBeTruthy()
  })

  it('"Editar" solo en borradores y con permiso de crear', async () => {
    setup(DRAFT)
    await screen.findByRole('heading', { name: 'FAC-000011 · Sarai Rodríguez' })
    expect(detail('NCF')).toBe(NCF_PENDING)
    expect(screen.getByRole('link', { name: 'Editar' }).getAttribute('href')).toBe(`${DRAFT}/edit`)
    cleanup()
    setup(DRAFT, { permissions: CASHIER })
    await screen.findByRole('heading', { name: 'FAC-000011 · Sarai Rodríguez' })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    cleanup()
    setup(FIRST)
    await screen.findByRole('heading', { name: 'FAC-000001 · Sarai Rodríguez' })
    expect(detail('NCF')).toBe('B0100000001')
    // Emitida antes de pedir el medio de pago.
    expect(detail('Medio de pago')).toBe('No especificado')
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })
})

describe('API simulada', () => {
  const body = (changes: Json = {}): Json => ({
    customerId: JOAN, receiptType: 'CREDITO_FISCAL', paymentCondition: 'CASH', issueDate: '2026-12-20', status: 'ISSUED',
    lines: [{ productId: '00000000-0000-4000-a000-000100000000', quantity: '1', unitPrice: '100.00', itbisRate: '18.00' }],
    ...(changes.paymentCondition === 'CREDIT' ? {} : PAID), ...changes,
  })
  const post = (data: Json, key: string = crypto.randomUUID()) => callApi('POST', '/invoices', data, { 'Idempotency-Key': key })
  beforeEach(() => server.use(...createInvoicesHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 })))

  it('el NCF lo asigna el servidor, correlativo por serie; enviarlo es 400', async () => {
    expect((await post(body())).json.data).toMatchObject({ ncf: 'B0100000007', paymentStatus: 'PAID', balance: '0.00' })
    expect((await post(body({ customerId: ANGEL, receiptType: 'CONSUMIDOR_FINAL' }))).json.data).toMatchObject({ ncf: 'B0200000005' })
    const credit = await post(body({ paymentCondition: 'CREDIT', dueDate: '2027-01-19' }))
    expect(credit.json.data).toMatchObject({ ncf: 'B0100000008', paymentStatus: 'PENDING' })
    // Saldo = total, calculado con el precio del catálogo (no con el que envía el cuerpo).
    expect((credit.json.data as Json).balance).toBe(((credit.json.data as Json).totals as Json).total)
    expect(await post(body({ ncf: 'B0100009999' }))).toMatchObject({ status: 400, json: { data: 'ncf: campo no permitido' } })
  })

  it('emitir con fecha futura es 400; en borrador se admite', async () => {
    expect(await post(body({ issueDate: '2999-01-01' }))).toMatchObject({ status: 400, json: { data: 'issueDate: No puede ser posterior a hoy' } })
    expect(await post(body({ issueDate: '2999-01-01', status: 'DRAFT' }))).toMatchObject({ status: 201 })
  })

  it('el precio unitario es el del catálogo aunque el cuerpo envíe otro', async () => {
    const line = (body().lines as Json[])[0]
    const created = (await post(body({ lines: [{ ...line, unitPrice: '0.01' }] }))).json.data as { lines: { unitPrice: string }[] }
    expect(created.lines[0]?.unitPrice).not.toBe('0.01')
  })

  it('validaciones: crédito fiscal sin RNC, vencimiento con contado, clave ausente', async () => {
    expect(await post(body({ customerId: ANGEL }))).toMatchObject({ status: 400, json: { data: `receiptType: ${TAX_ID_REQUIRED}` } })
    expect(await post(body({ dueDate: '2027-01-01' }))).toMatchObject({ status: 400, json: { data: expect.stringContaining('dueDate:') } })
    expect((await callApi('POST', '/invoices', body())).status).toBe(400)
  })

  it('exento exige tasa 0; la secuencia agotada es 400 en receiptType y no consume NCF', async () => {
    const exempt = { productId: '00000000-0000-4000-a000-000100000000', quantity: '1', unitPrice: '100.00', itbisRate: '18.00', itbisExempt: true }
    expect(await post(body({ lines: [exempt] }))).toMatchObject({ status: 400, json: { data: `lines[0].itbisRate: ${EXEMPT_RATE}` } })
    exhaustNcfSequence(1, 'CREDITO_FISCAL')
    expect(await post(body())).toMatchObject({ status: 400, json: { data: `receiptType: ${NCF_EXHAUSTED}` } })
    // Los borradores no consumen NCF: se siguen guardando.
    expect((await post(body({ status: 'DRAFT' }))).status).toBe(201)
  })

  it('contado sin medio o cuenta es 400 al emitir; con crédito no se admiten', async () => {
    const missing = await post(body({ paymentMethod: undefined, paymentAccount: undefined }))
    expect(missing).toMatchObject({ status: 400, json: { data: expect.stringContaining('paymentMethod: Es obligatorio') } })
    expect(missing.json.data).toContain('paymentAccount: Es obligatorio')
    expect(await post(body({ paymentCondition: 'CREDIT', dueDate: '2027-01-19', paymentMethod: 'CASH' })))
      .toMatchObject({ status: 400, json: { data: `paymentMethod: ${ONLY_CASH}` } })
  })

  it('409 enmascarado: versión vieja y factura ya emitida', async () => {
    const created = (await post(body({ status: 'DRAFT' }))).json.data as Json
    const put = (changes: Json) => callApi('PUT', `/invoices/${String(created.id)}`, body({ status: 'DRAFT', ...changes }))
    expect((await put({ version: 5 })).status).toBe(409)
    expect((await put({ version: 0, status: 'ISSUED' })).status).toBe(200)
    expect((await put({ version: 1 })).status).toBe(409)
  })

  it('idempotencia: la misma clave devuelve la misma factura sin gastar otro NCF', async () => {
    const key = crypto.randomUUID()
    const first = (await post(body(), key)).json.data as Json
    const second = (await post(body({ notes: 'otra' }), key)).json.data as Json
    expect(second.id).toBe(first.id)
    expect((await post(body())).json.data).toMatchObject({ ncf: 'B0100000008' })
  })
})
