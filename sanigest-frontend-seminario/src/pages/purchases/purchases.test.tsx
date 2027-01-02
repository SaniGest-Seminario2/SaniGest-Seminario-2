// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider, type InitialEntry } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock, setMockUnits } from '@/mocks/products'
import { createPurchasesHandlers, resetPurchasesMock } from '@/mocks/purchases'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { ALREADY_REGISTERED, UNCERTAIN, CASH_NOTICE, CREDIT_NOTICE, RANGE_ERROR, CASH_PAYMENTS, DRAFT_PAYMENTS, NO_PAYABLES_ACCESS, COMPLETE_RECEPTION, DRAFT_RECEPTION, NO_RECEPTIONS, RECEPTION_CHANGED, RECEPTION_UNCERTAIN, NOTE_CHANGED, NOTE_TAXES_LABEL, NOTE_TITLE, DRAFT_NOTES, NO_NOTES, NOTES_WITHOUT_NCF, ADDED_TAXES_LABEL } from '@/constants/purchases'
import { NCF_REQUIRED } from '@/schemas/purchases'
import { OVER_ITBIS } from '@/services/purchases/purchaseTaxes'
import { ITBIS_OVER_RATE, NCF_MESSAGES, overTax } from '@/services/purchases/supplierNotes'
import { NOTHING_RECEIVED } from '@/schemas/receptions'

/** Purchases and expenses screens on the real routes, with the menu and the supplier and product mocks. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
  vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetPurchasesMock()
  resetProductsMock()
  resetMovementsMock()
  resetSuppliersMock()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

const ALL = ['PURCHASES_READ', 'DGII_MODULES', 'PURCHASES_CREATE', 'PURCHASES_UPDATE', 'EXPENSES_READ', 'EXPENSES_CREATE', 'EXPENSES_UPDATE',
  'SUPPLIERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
const purchasePath = (index: number) => `/purchases/00000000-0000-4000-b000-0001${String(index).padStart(8, '0')}`
/** CMP-000001: cash purchase from OfiCentro Dominicana, 10 × Papel bond A4. */
const FIRST = purchasePath(0)
/** CMP-000011: purchase draft (2 × Cartucho de tinta). */
const DRAFT = purchasePath(10)
/** CMP-000012: expense draft (advertising). */
const EXPENSE_DRAFT = purchasePath(11)
/** Accountant: reads everything and only creates and edits expenses (EXPENSES_*), as in company-service. */
const ACCOUNTANT = ['PURCHASES_READ', 'EXPENSES_READ', 'EXPENSES_CREATE', 'EXPENSES_UPDATE', 'SUPPLIERS_READ', 'PRODUCTS_READ']
const PURCHASES_URL = apiUrl('/companies/1/purchases')

type Json = Record<string, unknown>

function setup(entry: InitialEntry, { permissions = ALL } = {}) {
  const writes: { method: string; key: string | null; body: Json }[] = []
  const captureRequest = async ({ request }: { request: Request }) => {
    writes.push({ method: request.method, key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as Json })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(PURCHASES_URL, captureRequest),
    http.put(`${PURCHASES_URL}/:id`, captureRequest),
    ...createPurchasesHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }),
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
async function callApi(method: string, path: string, body?: Json): Promise<Json> {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }, body: body && JSON.stringify(body),
  })
  expect(response.ok).toBe(true)
  return (await response.json() as { data: Json }).data
}
/** Reads a document from the simulated data before mounting the screen. */
async function callApiWithHandlers(path: string): Promise<Json> {
  server.use(...createPurchasesHandlers({ latencyMs: 0 }), ...createSuppliersHandlers({ latencyMs: 0 }), ...createProductsHandlers({ latencyMs: 0 }))
  return callApi('GET', path)
}
/** Rewrites the draft from another session, changing `changes`. */
async function editElsewhere(path: string, changes: Json) {
  const day = await callApi('GET', path)
  const lines = (day.lines as Json[]).map((line) => ({
    productId: line.productId, quantity: line.quantity, unitCost: line.unitCost, discountPercent: line.discountPercent, itbisRate: line.itbisRate,
  }))
  await callApi('PUT', path, {
    type: day.type, supplierId: day.supplierId, documentDate: day.documentDate, receiptType: day.receiptType, ncf: day.ncf,
    supplierInvoiceNumber: day.supplierInvoiceNumber, paymentCondition: day.paymentCondition, status: 'DRAFT',
    receptionStatus: day.receptionStatus, lines, version: day.version, ...changes,
  })
}

const getSelect = (label: RegExp | string) => screen.getByLabelText(label) as HTMLSelectElement
const getField = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const getButton = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((option) => option.text)
const valueOf = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const totalOf = (label: string) => within(screen.getByLabelText('Totales')).getByText(label, { selector: 'dt' }).nextElementSibling?.textContent
const getLine = (count: number) => screen.getByRole('group', { name: `Artículo ${count}` })

describe('list', () => {
  const rowOf = async (text: string) => (await screen.findByRole('cell', { name: text })).closest('tr') as HTMLElement
  const cellTexts = (row: HTMLElement) => within(row).getAllByRole('cell').slice(0, 8).map((td) => td.textContent)

  it('header, menu, six indicators, filters and columns from the mockup', async () => {
    setup('/purchases')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Compras y gastos' })).toBeTruthy()
    expect(screen.getByText('Control de adquisiciones y obligaciones comerciales.')).toBeTruthy()
    expect(screen.getByRole('link', { name: '+ Registrar compra o gasto' })).toBeTruthy()
    expect(screen.getByRole('navigation', { name: 'Ruta' }).textContent).toBe('Compras y gastos')
    await waitFor(() => expect(valueOf('Gastos operativos')).toBe('RD$ 54,116.00'))
    for (const label of ['Compras', 'Activos', 'Saldo pendiente', 'Importe pagado de estas operaciones', 'Total de operaciones']) {
      expect(valueOf(label)).toMatch(/^RD\$ [\d,]+\.\d{2}$/)
    }
    expect(screen.getByPlaceholderText('Buscar proveedor, documento o concepto')).toBeTruthy()
    expect(optionsOf(getSelect('Tipo'))).toEqual(['Todas las operaciones', 'Compra', 'Gasto', 'Activo'])
    expect(optionsOf(getSelect('Estado'))).toEqual(['Todos los estados', 'Pagado', 'Pendiente', 'Parcial', 'Borrador'])
    expect(getField('Desde').type).toBe('date')
    expect(getField('Hasta').type).toBe('date')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(
      ['Documento', 'Concepto', 'Proveedor', 'Fecha', 'Tipo', 'Total', 'Saldo', 'Estado', 'Acciones'])
    expect(screen.getByText('Mostrando 10 de 12 registros')).toBeTruthy()
  })

  it('rows: the first line and "+N", balance and status; "Ver detalle" leads to the detail page', async () => {
    const { router } = setup('/purchases')
    expect(cellTexts(await rowOf('CMP-000011')).at(-1)).toBe('Borrador')
    // The oldest ones are on the last page.
    await userEvent.click(screen.getByRole('button', { name: 'Siguiente' }))
    expect(cellTexts(await rowOf('CMP-000001')))
      .toEqual(['CMP-000001', 'Papel bond A4', 'OfiCentro Dominicana', '03/11/2026', 'Compra', 'RD$ 2,950.00', 'RD$ 0.00', 'Pagado'])
    expect(cellTexts(await rowOf('CMP-000002')).slice(1, 2)).toEqual(['Cartucho de tinta +1'])
    await userEvent.click(within(await rowOf('CMP-000001')).getByRole('link', { name: 'Ver detalle' }))
    await screen.findByRole('heading', { name: 'CMP-000001 · OfiCentro Dominicana' })
    expect(router.state.location.pathname).toBe(FIRST)
  })

  it('filters go to the URL and recalculate the indicators; Desde > Hasta does not query', async () => {
    const { router } = setup('/purchases')
    await screen.findByRole('table')
    await userEvent.selectOptions(getSelect('Tipo'), 'Gasto')
    await waitFor(() => expect(router.state.location.search).toBe('?type=EXPENSE'))
    await waitFor(() => expect(valueOf('Compras')).toBe('RD$ 0.00'))
    expect(valueOf('Total de operaciones')).toBe('RD$ 54,116.00')
    await userEvent.selectOptions(getSelect('Estado'), 'Borrador')
    await waitFor(() => expect(screen.getByText('Mostrando 1 de 1 registros')).toBeTruthy())
    expect(new URLSearchParams(router.state.location.search).get('status')).toBe('DRAFT')

    await userEvent.type(getField('Desde'), '2026-12-10')
    await userEvent.type(getField('Hasta'), '2026-12-01')
    expect(await screen.findByText(RANGE_ERROR)).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
    expect(valueOf('Total de operaciones')).toBe('—')
    expect(new URLSearchParams(router.state.location.search).get('to')).toBe('2026-12-01')
  })

  it('debounced search in ?q= and empty "No hay operaciones para mostrar"', async () => {
    const { router } = setup('/purchases?q=electricidad')
    expect(await screen.findByRole('cell', { name: 'Factura de electricidad de noviembre' })).toBeTruthy()
    expect((screen.getByRole('searchbox') as HTMLInputElement).value).toBe('electricidad')
    await userEvent.clear(screen.getByRole('searchbox'))
    await userEvent.type(screen.getByRole('searchbox'), 'zzz')
    expect(await screen.findByText('No hay operaciones para mostrar')).toBeTruthy()
    expect(router.state.location.search).toBe('?q=zzz')
    expect(screen.getByText('Mostrando 0 de 0 registros')).toBeTruthy()
  })

  it('with only PURCHASES_READ there is no "+ Registrar compra o gasto"', async () => {
    setup('/purchases', { permissions: ['PURCHASES_READ'] })
    await screen.findByRole('table')
    expect(screen.queryByRole('link', { name: '+ Registrar compra o gasto' })).toBeNull()
  })
})

describe('access', () => {
  it('without VITE_FEATURE_PURCHASES the routes do not exist and it is not in the menu', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'false')
    setup('/purchases')
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Compras y gastos' })).toBeNull()
  })

  it('without PURCHASES_READ: no access; without PURCHASES_CREATE the creation form does not open', async () => {
    setup('/purchases', { permissions: ['COMPANY_READ'] })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Compras y gastos' })).toBeNull()
  })

  it('the menu shows Compras y gastos with PURCHASES_READ', async () => {
    setup('/purchases', { permissions: ['PURCHASES_READ'] })
    expect(await screen.findByRole('link', { name: 'Compras y gastos' })).toBeTruthy()
  })

  it('with only EXPENSES_READ there is access too, and the "Tipo" filter only offers expenses', async () => {
    setup('/purchases', { permissions: ['EXPENSES_READ'] })
    expect(await screen.findByRole('link', { name: 'Compras y gastos' })).toBeTruthy()
    await screen.findByRole('table')
    const type = screen.getByRole('combobox', { name: 'Tipo' })
    const labels = Array.from(type.querySelectorAll('option')).map((option) => option.textContent)
    expect(labels).toEqual(['Todas las operaciones', 'Gasto'])
  })

  it('by role: indicators of the readable types, and a disallowed type in the URL is discarded', async () => {
    const MANAGER = ['PURCHASES_READ', 'PURCHASES_CREATE', 'PURCHASES_UPDATE', 'SUPPLIERS_READ', 'PRODUCTS_READ']
    const VIEWER = ['PURCHASES_READ', 'EXPENSES_READ', 'SUPPLIERS_READ', 'PRODUCTS_READ']
    const types: (string | null)[] = []
    server.use(http.get(PURCHASES_URL, ({ request }) => { types.push(new URL(request.url).searchParams.get('type')) }))
    setup('/purchases?type=EXPENSE', { permissions: MANAGER })
    await screen.findByRole('table')
    expect(screen.queryByText('Gastos operativos')).toBeNull()
    expect(screen.getByText('Activos')).toBeTruthy()
    expect(screen.getByRole('link', { name: '+ Registrar compra o gasto' })).toBeTruthy()
    expect(types.every((tender) => tender === null)).toBe(true)
    cleanup()
    setup('/purchases', { permissions: VIEWER })
    await screen.findByRole('table')
    expect(screen.getByText('Gastos operativos')).toBeTruthy()
    expect(screen.queryByRole('link', { name: '+ Registrar compra o gasto' })).toBeNull()
  })

  it('without PRODUCTS_READ "Compra" is not offered in the creation form', async () => {
    setup('/purchases/new', { permissions: ALL.filter((part) => part !== 'PRODUCTS_READ') })
    const type = await screen.findByRole('combobox', { name: 'Tipo de operación' }) as HTMLSelectElement
    expect(Array.from(type.options).map((option) => option.value)).toEqual(['EXPENSE', 'ASSET'])
  })

  it('with only EXPENSES_CREATE the creation form opens as an expense and offers neither purchases nor assets', async () => {
    setup({ pathname: '/purchases/new', state: { from: '/purchases' } }, { permissions: ACCOUNTANT })
    await screen.findByRole('heading', { name: 'Registrar compra o gasto' })
    const type = await screen.findByRole('combobox', { name: 'Tipo de operación' }) as HTMLSelectElement
    expect(type.value).toBe('EXPENSE')
    expect(Array.from(type.options).map((option) => option.value)).toEqual(['EXPENSE'])
  })

  it('"Editar" depends on the type\'s permission: an accountant edits expenses but not purchases', async () => {
    setup(EXPENSE_DRAFT, { permissions: ACCOUNTANT })
    await screen.findByRole('heading', { name: /^CMP-000012/ })
    expect(screen.getByRole('link', { name: 'Editar' })).toBeTruthy()
    cleanup()
    setup(DRAFT, { permissions: ACCOUNTANT })
    await screen.findByRole('heading', { name: 'CMP-000011 · Comercial La Duarte' })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })
})

/** The one that was just registered: the first of the list. */
const createdId = async () => ((await callApi('GET', '/purchases')).items as { id: string; number: string }[])
  .reduce((last, purchase) => (purchase.number > last.number ? purchase : last)).id

describe('form', () => {
  async function openNew(options?: Parameters<typeof setup>[1]) {
    const view = setup({ pathname: '/purchases/new', state: { from: '/purchases' } }, options)
    await screen.findByRole('heading', { name: 'Registrar compra o gasto' })
    // Suppliers and products of the catalog loaded.
    await waitFor(() => expect(optionsOf(getSelect(/^Proveedor/))).toContain('OfiCentro Dominicana'))
    await waitFor(() => expect(optionsOf(within(getLine(1)).getByLabelText(/^Producto del catálogo/) as HTMLSelectElement)).toContain('Papel bond A4'))
    return view
  }
  async function fillPurchase() {
    await userEvent.selectOptions(getSelect(/^Proveedor/), 'OfiCentro Dominicana')
    await userEvent.selectOptions(within(getLine(1)).getByLabelText(/^Producto del catálogo/), 'Papel bond A4')
    await waitFor(() => expect(optionsOf(getSelect(/^Cuenta\*?$/))).toContain('Caja chica'))
    await userEvent.selectOptions(getSelect(/^Cuenta\*?$/), 'Caja chica')
  }

  it('mockup structure, today by default, cost proposed from the catalog and totals', async () => {
    await openNew()
    expect(optionsOf(getSelect(/^Tipo de operación/))).toEqual(['Compra de mercancía o suministros', 'Gasto operativo', 'Adquisición de activos'])
    expect(getField(/^Fecha del documento/).value).toMatch(/^\d{4}-\d{2}-\d{2}$/)
    expect(optionsOf(getSelect(/^Tipo de comprobante/))).toEqual(['Crédito fiscal', 'Consumo', 'Compras', 'Gastos menores', 'Otro / No aplica'])
    expect(screen.queryByLabelText(/^Vencimiento/)).toBeNull()
    expect(screen.getByRole('heading', { name: 'Productos adquiridos' })).toBeTruthy()
    expect(screen.getByLabelText(/^Recepción/)).toBeTruthy()
    expect(screen.queryByLabelText(/Documento de soporte/)).toBeNull()
    expect(screen.getByText(CASH_NOTICE)).toBeTruthy()

    await fillPurchase()
    expect((within(getLine(1)).getByLabelText(/^Costo unitario \(RD\$\)/) as HTMLInputElement).value).toBe('250.00')
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '10')
    await userEvent.clear(within(getLine(1)).getByLabelText('Descuento (%)'))
    await userEvent.type(within(getLine(1)).getByLabelText('Descuento (%)'), '10')
    expect(within(getLine(1)).getByText(/Total del artículo/).textContent).toBe('Total del artículo: RD$ 2,655.00')
    expect(totalOf('Subtotal')).toBe('RD$ 2,500.00')
    expect(totalOf('Descuentos')).toBe('RD$ 250.00')
    expect(totalOf('ITBIS')).toBe('RD$ 405.00')
    expect(totalOf('Total')).toBe('RD$ 2,655.00')
  })

  it('buys by the box: the cost is that of the box and what is received, its units', async () => {
    setMockUnits(1, '00000000-0000-4000-a000-000100000003', [
      { unit: 'BOX', factor: '12', forSale: true, forPurchase: true }, { unit: 'UNIT', factor: '0.01', forSale: true, forPurchase: false }])
    const { writes } = await openNew()
    await fillPurchase()
    const line = within(getLine(1))
    const costField = () => line.getByLabelText<HTMLInputElement>(/^Costo unitario \(RD\$\)/)
    const unit = await line.findByLabelText<HTMLSelectElement>(/^Unidad$/)
    expect(optionsOf(unit)).toEqual(['Paquete', 'Caja de 12'])
    await userEvent.selectOptions(unit, 'Caja de 12')
    expect(costField().value).toBe('3,000.00')
    // One typed by hand is already that of the box: it is not changed.
    await userEvent.selectOptions(unit, 'Paquete')
    await userEvent.clear(costField())
    await userEvent.type(costField(), '1200')
    await userEvent.selectOptions(unit, 'Caja de 12')
    expect(costField().value).toBe('1,200.00')
    await userEvent.clear(line.getByLabelText(/^Cantidad/))
    await userEvent.type(line.getByLabelText(/^Cantidad/), '2')
    await userEvent.type(getField(/^NCF/), 'B0100000991')
    await userEvent.click(getButton('Registrar operación'))
    await userEvent.click(within(await screen.findByRole('dialog', { name: '¿Registrar la operación?' })).getByRole('button', { name: 'Registrar operación' }))
    expect(await screen.findByRole('cell', { name: 'Caja de 12' })).toBeTruthy()
    expect(writes[0].body.lines).toMatchObject([{ unit: 'BOX', quantity: '2', unitCost: '1200.00' }])
    const receptions = await callApi('GET', `/purchases/${await createdId()}/receptions`)
    expect(receptions.products).toMatchObject([{ ordered: '24', pending: '24' }])
  })

  it('add and remove items; without any it is not saved', async () => {
    const { writes } = await openNew()
    await fillPurchase()
    await userEvent.click(getButton('+ Agregar artículo'))
    expect(screen.getAllByRole('group', { name: /^Artículo/ })).toHaveLength(2)
    await userEvent.click(within(getLine(2)).getByRole('button', { name: 'Eliminar' }))
    await userEvent.click(within(getLine(1)).getByRole('button', { name: 'Eliminar' }))
    expect(screen.queryByRole('group', { name: /^Artículo/ })).toBeNull()
    expect(totalOf('Total')).toBe('RD$ 0.00')
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText('Agrega al menos un artículo')).toBeTruthy()
    expect(writes).toHaveLength(0)
  })

  it('changing the type with items asks for confirmation and discards the previous data', async () => {
    const { writes } = await openNew()
    await fillPurchase()
    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Gasto operativo')
    const dialog = await screen.findByRole('dialog', { name: '¿Cambiar el tipo de operación?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Mantener el tipo' }))
    expect(getSelect(/^Tipo de operación/).value).toBe('PURCHASE')
    expect(screen.getByRole('group', { name: 'Artículo 1' })).toBeTruthy()

    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Gasto operativo')
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Cambiar y descartar' }))
    expect(screen.getByRole('heading', { name: 'Detalle del gasto' })).toBeTruthy()
    expect(optionsOf(getSelect(/^Categoría\*?$/))).toEqual(['Electricidad', 'Alquiler', 'Internet y telefonía', 'Transporte', 'Mantenimiento',
      'Publicidad', 'Servicios profesionales', 'Otros'])
    expect(optionsOf(getSelect(/^ITBIS\*?$/))).toEqual(['18%', '16%', 'Sin ITBIS'])
    await userEvent.type(getField(/^Concepto/), 'Luz de diciembre')
    await userEvent.type(getField(/^Importe sin ITBIS \(RD\$\)/), '1000')
    expect(totalOf('Total')).toBe('RD$ 1,180.00')

    // Without data it does not ask.
    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Adquisición de activos')
    expect(await screen.findByRole('dialog')).toBeTruthy()
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cambiar y descartar' }))
    expect(screen.getByRole('heading', { name: 'Detalle de activos' })).toBeTruthy()
    expect(within(getLine(1)).getByLabelText(/^Descripción del activo/)).toBeTruthy()
    expect(optionsOf(getSelect(/^Categoría del activo/))).toEqual(['Equipos informáticos', 'Mobiliario', 'Maquinaria', 'Vehículos', 'Otros activos'])
    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Compra de mercancía o suministros')
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
  })

  it('expense: the expense type follows the category, and goods and services are separated', async () => {
    const { writes } = await openNew()
    expect(getSelect(/^Tipo de gasto/).value).toBe('COST_OF_SALES')
    expect(screen.queryByLabelText(/^Qué se compró/)).toBeNull()
    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Gasto operativo')
    expect(getSelect(/^Tipo de gasto/).value).toBe('WORK_SUPPLIES_SERVICES')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Alquiler')
    expect(getSelect(/^Tipo de gasto/).value).toBe('LEASES')
    // One chosen by hand is respected.
    await userEvent.selectOptions(getSelect(/^Tipo de gasto/), '11 · Gastos de seguros')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Otros')
    expect(getSelect(/^Tipo de gasto/).value).toBe('INSURANCE')

    await userEvent.selectOptions(getSelect(/^Proveedor/), 'OfiCentro Dominicana')
    await userEvent.type(getField(/^Concepto/), 'Seguro y extintores')
    await userEvent.type(getField(/^Importe sin ITBIS \(RD\$\)/), '1000')
    await userEvent.selectOptions(getSelect(/^Qué se compró/), 'Bienes y servicios')
    await userEvent.type(getField(/^Parte de servicios/), '1200')
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText('No puede superar el importe sin ITBIS')).toBeTruthy()
    await userEvent.clear(getField(/^Parte de servicios/))
    await userEvent.type(getField(/^Parte de servicios/), '700')
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Operación guardada')
    expect(writes.at(-1)?.body).toMatchObject({ costType: 'INSURANCE', servicesAmount: '700.00' })
    expect(await screen.findByText('11 · Gastos de seguros', { selector: 'dd' })).toBeTruthy()
    expect(totalOf('Bienes sin ITBIS')).toBe('RD$ 300.00')
    expect(totalOf('Servicios sin ITBIS')).toBe('RD$ 700.00')
  })

  it('legal tip and ITBIS destination: they add to the total, are saved, and the detail page and the note take them into account', async () => {
    const { writes } = await openNew()
    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Gasto operativo')
    await userEvent.selectOptions(getSelect(/^Proveedor/), 'OfiCentro Dominicana')
    await waitFor(() => expect(optionsOf(getSelect(/^Cuenta\*?$/))).toContain('Caja chica'))
    await userEvent.selectOptions(getSelect(/^Cuenta\*?$/), 'Caja chica')
    await userEvent.type(getField(/^Concepto/), 'Almuerzo con clientes')
    await userEvent.type(getField(/^Importe sin ITBIS \(RD\$\)/), '1000')
    await userEvent.type(getField(/^NCF o e-NCF/), 'E310000000001')
    expect(screen.queryByLabelText(/^Propina legal/)).toBeNull()
    await userEvent.click(getField(ADDED_TAXES_LABEL))
    expect(screen.getByText('El 10 % del importe sin ITBIS son RD$ 100.00.')).toBeTruthy()
    await userEvent.type(getField(/^Propina legal/), '100')
    expect([totalOf('Propina legal'), totalOf('Total')]).toEqual(['RD$ 100.00', 'RD$ 1,280.00'])

    await userEvent.selectOptions(getSelect(/^Uso del ITBIS/), 'Se reparte')
    await userEvent.type(getField(/^ITBIS llevado al costo/), '100')
    await userEvent.type(getField(/^ITBIS sujeto a proporcionalidad/), '90')
    await userEvent.click(getButton('Registrar operación'))
    expect(await screen.findByText(OVER_ITBIS)).toBeTruthy()
    await userEvent.selectOptions(getSelect(/^Uso del ITBIS/), 'Va completo al costo')
    await userEvent.click(getButton('Registrar operación'))
    await userEvent.click(within(await screen.findByRole('dialog', { name: '¿Registrar la operación?' })).getByRole('button', { name: 'Registrar operación' }))
    await screen.findByText('Operación guardada')
    expect(writes[0].body.taxes).toEqual({
      selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '100.00', itbisToCost: '180.00', itbisProportional: '0.00',
    })
    await waitFor(() => expect([totalOf('Propina legal'), totalOf('Total')]).toEqual(['RD$ 100.00', 'RD$ 1,280.00']))
    expect(screen.getByText('ITBIS llevado al costo').nextElementSibling?.textContent).toBe('RD$ 180.00')
    expect(screen.queryByText('ITBIS sujeto a proporcionalidad')).toBeNull()
    await userEvent.click(screen.getByRole('tab', { name: /^Notas/ }))
    await userEvent.click(await screen.findByRole('button', { name: NOTE_TITLE }))
    const dialog = within(await screen.findByRole('dialog', { name: NOTE_TITLE }))
    const typeInto = async (label: RegExp, text: string) => {
      await userEvent.clear(dialog.getByLabelText(label))
      await userEvent.type(dialog.getByLabelText(label), text)
    }
    for (const [label, text] of [[/^NCF/, 'B0400000001'], [/^Servicios/, '500'], [/^Motivo/, 'Menos comensales']] as const) await typeInto(label, text)
    await userEvent.click(dialog.getByLabelText(NOTE_TAXES_LABEL))
    await typeInto(/^Propina legal/, '100.01')
    await typeInto(/^Otros impuestos/, '1')
    await userEvent.selectOptions(dialog.getByLabelText(/^Cuenta/), accountIdOf(1, 'PETTY_CASH'))
    await userEvent.click(dialog.getByRole('button', { name: 'Registrar nota' }))
    expect(await dialog.findByText(overTax('100.00'))).toBeTruthy()
    expect(dialog.getByText(overTax('0.00'))).toBeTruthy()
    await typeInto(/^Otros impuestos/, '0')
    await typeInto(/^Propina legal/, '50')
    expect(dialog.getByText('Total de la nota').nextElementSibling?.textContent).toBe('RD$ 640.00')
    await userEvent.click(dialog.getByRole('button', { name: 'Registrar nota' }))
    expect(await screen.findByText('Nota NPR-000001 registrada.')).toBeTruthy()
    const row = within((await screen.findByText('B0400000001')).closest('tr') as HTMLElement)
    expect(row.getByText('Propina legal RD$ 50.00')).toBeTruthy()
  })

  it('cash expense with withholding: only sent on registering, and the detail page shows it', async () => {
    vi.stubEnv('VITE_FEATURE_PAYABLES', 'true')
    const { writes } = await openNew({ permissions: [...ALL, 'PAYABLES_READ'] })
    await userEvent.selectOptions(getSelect(/^Tipo de operación/), 'Gasto operativo')
    await userEvent.selectOptions(getSelect(/^Proveedor/), 'OfiCentro Dominicana')
    await waitFor(() => expect(optionsOf(getSelect(/^Cuenta\*?$/))).toContain('Caja chica'))
    await userEvent.selectOptions(getSelect(/^Cuenta\*?$/), 'Caja chica')
    await userEvent.type(getField(/^Concepto/), 'Asesoría legal')
    await userEvent.type(getField(/^Importe sin ITBIS \(RD\$\)/), '1000')
    await userEvent.type(getField(/^NCF o e-NCF/), 'E310000000001')
    await userEvent.click(getField('Retener impuestos al proveedor'))
    // Company with an e-CF: the concepts of Norma 02-05 are not offered.
    await waitFor(() => expect(optionsOf(getSelect(/^Retención de ITBIS/))).toEqual(['No retener', 'Persona física o informal · 100 %']))
    await userEvent.selectOptions(getSelect(/^Retención de ISR/), 'Honorarios · 15 %')
    expect(getField(/^Servicios sin ITBIS/).value).toBe('1,000.00')
    expect(screen.getByText(/El proveedor recibe/).textContent).toContain('El proveedor recibe: RD$ 1,030.00')
    await userEvent.click(getButton('Registrar operación'))
    await userEvent.click(within(await screen.findByRole('dialog', { name: '¿Registrar la operación?' })).getByRole('button', { name: 'Registrar operación' }))
    await screen.findByText('Operación guardada')
    expect(writes[0].body.withholding).toEqual({ isrConcept: 'ISR_FEES', isrBase: '1000.00' })
    await waitFor(() => expect(valueOf('ISR retenido')).toBe('RD$ 150.00'))
    expect(valueOf('Pagado')).toBe('RD$ 1,180.00')
  })

  it('withholdings are not offered on credit or without access to payables', async () => {
    vi.stubEnv('VITE_FEATURE_PAYABLES', 'true')
    await openNew({ permissions: [...ALL, 'PAYABLES_READ'] })
    expect(screen.getByLabelText('Retener impuestos al proveedor')).toBeTruthy()
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Crédito')
    expect(screen.queryByLabelText('Retener impuestos al proveedor')).toBeNull()
    cleanup()
    await openNew()
    expect(screen.queryByLabelText('Retener impuestos al proveedor')).toBeNull()
  })

  it("credit: due date proposed from the settings' term and the payables notice", async () => {
    await openNew()
    await userEvent.clear(getField(/^Fecha del documento/))
    await userEvent.type(getField(/^Fecha del documento/), '2026-12-15')
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Crédito')
    expect(getField(/^Vencimiento/).value).toBe('2027-01-14')
    expect(screen.getByText(CREDIT_NOTICE)).toBeTruthy()
  })

  it('an invalid NCF and an earlier due date are not sent', async () => {
    const { writes } = await openNew()
    await fillPurchase()
    await userEvent.type(getField(/^NCF o e-NCF/), 'B01123')
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Crédito')
    await userEvent.clear(getField(/^Vencimiento/))
    await userEvent.type(getField(/^Vencimiento/), '2000-01-01')
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText(/^Debe ser un NCF/)).toBeTruthy()
    expect(screen.getByText('Debe ser igual o posterior a la fecha del documento')).toBeTruthy()
    expect(writes).toHaveLength(0)
  })

  it('"Guardar borrador" saves without asking; with a double click, a single request', async () => {
    const { writes, router } = await openNew()
    await fillPurchase()
    await userEvent.dblClick(getButton('Guardar borrador'))
    await screen.findByText('Operación guardada')
    expect(writes).toHaveLength(1)
    expect(writes[0].key).toMatch(/^[0-9a-f-]{36}$/)
    expect(writes[0].body).toMatchObject({ type: 'PURCHASE', status: 'DRAFT', paymentCondition: 'CASH' })
    expect(writes[0].body).not.toHaveProperty('expense')
    expect(router.state.location.pathname).toMatch(/^\/purchases\/[0-9a-f-]{36}$/)
    expect(await screen.findByRole('heading', { name: /^CMP-000013 · OfiCentro Dominicana$/ })).toBeTruthy()
    expect(screen.getAllByText('Borrador').length).toBeGreaterThan(0)
  })

  it('registering requires NCF and cost greater than 0; a draft may leave them pending', async () => {
    const { writes } = await openNew()
    await fillPurchase()
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Costo unitario/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Costo unitario/), '0')
    await userEvent.click(getButton('Registrar operación'))
    expect(await screen.findByText(NCF_REQUIRED)).toBeTruthy()
    expect(within(getLine(1)).getByText('Debe ser mayor que 0')).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(writes).toHaveLength(0)
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Operación guardada')
    expect(writes[0].body.status).toBe('DRAFT')
  })

  it('cash: registering requires the account and, with a check, the reference; with credit they are not asked for', async () => {
    const { writes } = await openNew()
    await fillPurchase()
    await userEvent.type(getField(/^NCF o e-NCF/), 'B0100000001')
    await userEvent.selectOptions(getSelect(/^Medio de pago/), 'Cheque')
    // The chosen cash account does not correspond to a check, and there are two banks: it asks again.
    await waitFor(() => expect(getSelect(/^Cuenta\*?$/).value).toBe(''))
    await userEvent.click(getButton('Registrar operación'))
    await waitFor(() => expect(getSelect(/^Cuenta\*?$/).getAttribute('aria-invalid')).toBe('true'))
    expect(getField(/^Referencia del pago/).getAttribute('aria-invalid')).toBe('true')
    expect(screen.queryByRole('dialog')).toBeNull()
    await userEvent.selectOptions(getSelect(/^Condición de pago/), 'Crédito')
    expect(screen.queryByLabelText(/^Cuenta\*?$/)).toBeNull()
    await userEvent.click(getButton('Registrar operación'))
    expect(await screen.findByRole('dialog', { name: '¿Registrar la operación?' })).toBeTruthy()
    expect(writes).toHaveLength(0)
  })

  it('"Registrar operación" confirms that it cannot be edited later and registers', async () => {
    const { writes } = await openNew()
    await fillPurchase()
    await userEvent.type(getField(/^NCF o e-NCF/), 'B0100000001')
    await userEvent.click(getButton('Registrar operación'))
    const dialog = await screen.findByRole('dialog', { name: '¿Registrar la operación?' })
    expect(within(dialog).getByText('Una vez registrada no podrá editarse.')).toBeTruthy()
    expect(writes).toHaveLength(0)
    await userEvent.dblClick(within(dialog).getByRole('button', { name: 'Registrar operación' }))
    await screen.findByText('Operación guardada')
    expect(writes).toHaveLength(1)
    expect(writes[0].body).toMatchObject({ status: 'REGISTERED', paymentMethod: 'CASH', paymentAccount: accountIdOf(1, 'PETTY_CASH') })
    expect(await screen.findByText('Caja chica', { selector: 'dd' })).toBeTruthy()
    expect(screen.getByText('Efectivo', { selector: 'dd' })).toBeTruthy()
    expect(await screen.findByText('Pagado', { selector: 'span' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })

  it('504: "No sabemos si se guardó", without retrying; the manual retry uses the same key', async () => {
    const keys: (string | null)[] = []
    const { writes } = await openNew()
    server.use(http.post(PURCHASES_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      return keys.length === 1 ? fail(504) : undefined
    }))
    await fillPurchase()
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText(UNCERTAIN)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Revisar el listado' }).getAttribute('href')).toBe('/purchases')
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(keys).toHaveLength(1)
    await userEvent.click(getButton('Reintentar'))
    await screen.findByText('Operación guardada')
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
    expect(writes).toHaveLength(1)
  })

  it('400 from the server in a line is shown in its field', async () => {
    await openNew()
    server.use(http.post(PURCHASES_URL, () => fail(400, 'Error de validación', 'lines[0].quantity: Excede la existencia permitida')))
    await fillPurchase()
    await userEvent.click(getButton('Guardar borrador'))
    expect(await within(getLine(1)).findByText('Excede la existencia permitida')).toBeTruthy()
  })

  it('after a 400 the key is renewed only if the data changes', async () => {
    const keys: (string | null)[] = []
    await openNew()
    server.use(http.post(PURCHASES_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      return keys.length < 3 ? fail(400, 'Error de validación', 'notes: Inválido') : undefined
    }))
    await fillPurchase()
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Inválido')
    await userEvent.click(getButton('Guardar borrador'))
    await waitFor(() => expect(keys).toHaveLength(2))
    expect(keys[1]).toBe(keys[0])
    await userEvent.type(getField('Observaciones'), 'Otra')
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Operación guardada')
    expect(keys[2]).not.toBe(keys[0])
  })
})

describe('editing drafts', () => {
  const openEdit = async (path: string) => {
    const view = setup(`${path}/edit`)
    await screen.findByRole('heading', { name: /^Editar borrador CMP-/ })
    return view
  }

  it('loads the draft and saves with its version', async () => {
    const { writes } = await openEdit(DRAFT)
    await waitFor(() => expect(getSelect(/^Proveedor/).value).not.toBe(''))
    expect((within(getLine(1)).getByLabelText(/^Producto del catálogo/) as HTMLSelectElement).selectedOptions[0].text).toBe('Cartucho de tinta')
    await userEvent.clear(within(getLine(1)).getByLabelText(/^Cantidad/))
    await userEvent.type(within(getLine(1)).getByLabelText(/^Cantidad/), '3')
    await userEvent.click(getButton('Guardar borrador'))
    await screen.findByText('Operación guardada')
    expect(writes[0]).toMatchObject({ method: 'PUT', body: { version: 0, status: 'DRAFT' } })
    expect((writes[0].body.lines as Json[])[0].quantity).toBe('3')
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

  it('409 because another session registered it: it can no longer be edited', async () => {
    await openEdit(DRAFT)
    await editElsewhere(DRAFT, { status: 'REGISTERED', paymentMethod: 'CASH', paymentAccount: accountIdOf(1, 'GENERAL_CASH') })
    await userEvent.type(getField('Observaciones'), 'Mío')
    await userEvent.click(getButton('Guardar borrador'))
    expect(await screen.findByText(ALREADY_REGISTERED)).toBeTruthy()
  })

  it('a registered record does not open the form', async () => {
    setup(`${FIRST}/edit`)
    expect(await screen.findByText(ALREADY_REGISTERED)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Guardar borrador' })).toBeNull()
  })
})

describe('detail page', () => {
  it('title, indicators, detail with lines, tabs and actions', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => {})
    const { router } = setup({ pathname: FIRST, state: { from: '/purchases?type=PURCHASE' } })
    expect(await screen.findByRole('heading', { name: 'CMP-000001 · OfiCentro Dominicana' })).toBeTruthy()
    expect(valueOf('Total')).toBe('RD$ 2,950.00')
    expect(valueOf('Pagado')).toBe('RD$ 2,950.00')
    expect(valueOf('Pendiente')).toBe('RD$ 0.00')
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/purchases?type=PURCHASE')
    expect(screen.getAllByRole('tab').map((element) => element.textContent)).toEqual(['Detalle', 'Recepciones', 'Pagos', 'Notas del proveedor'])
    expect(screen.getByRole('tab', { name: 'Detalle' }).getAttribute('aria-selected')).toBe('true')
    expect(screen.getByText('Crédito fiscal')).toBeTruthy()
    expect(screen.getByRole('cell', { name: 'Papel bond A4' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    expect(screen.queryByText(/Ir a Cuentas por pagar/)).toBeNull()

    await userEvent.click(screen.getByRole('tab', { name: 'Pagos' }))
    expect(await screen.findByText(CASH_PAYMENTS)).toBeTruthy()
    expect(router.state.location.search).toBe('?tab=payments')
    // It keeps the list it came from.
    expect(screen.getByRole('link', { name: 'Volver al listado' }).getAttribute('href')).toBe('/purchases?type=PURCHASE')
    await userEvent.click(getButton('Imprimir'))
    expect(print).toHaveBeenCalledOnce()
  })

  it('Recepciones says whether the purchase added stock; an expense does not have that tab', async () => {
    const stored = await callApiWithHandlers(FIRST)
    for (const [changes, text] of [
      [{}, COMPLETE_RECEPTION], [{ status: 'DRAFT', receptionStatus: 'COMPLETE' }, DRAFT_RECEPTION],
    ] as const) {
      setup(`${FIRST}?tab=receptions`)
      server.use(http.get(apiUrl(`/companies/1${FIRST}`), () => ok({ ...stored, ...changes })))
      expect(await screen.findByText(text)).toBeTruthy()
      cleanup()
    }
    setup(`${EXPENSE_DRAFT}?tab=receptions`)
    expect(await screen.findByRole('tab', { name: 'Pagos' })).toBeTruthy()
    expect(screen.queryByRole('tab', { name: 'Recepciones' })).toBeNull()
    await userEvent.click(screen.getByRole('tab', { name: 'Pagos' }))
    expect(await screen.findByText(DRAFT_PAYMENTS)).toBeTruthy()
  })

  it('Pagos of a cash purchase: the money that went out, without what was withheld', async () => {
    const stored = await callApiWithHandlers(FIRST)
    const serve = (changes: Record<string, unknown>) => {
      setup(`${FIRST}?tab=payments`)
      server.use(http.get(apiUrl(`/companies/1${FIRST}`), () => ok({ ...stored, documentDate: '2026-12-20', ...changes })))
    }
    const shown = async (label: string) => (await within(await screen.findByRole('tabpanel')).findByText(label, { selector: 'dt' })).nextElementSibling?.textContent
    serve({ paymentMethod: 'TRANSFER', paymentReference: 'TR-77', isrWithheld: '100.00', itbisWithheld: '50.00' })
    expect(await shown('Monto')).toBe('RD$ 2,800.00')
    expect(await shown('Fecha')).toBe('20/12/2026')
    expect(await shown('Medio de pago')).toBe('Transferencia')
    expect(await shown('Referencia del pago')).toBe('TR-77')
    cleanup()
    // From before the method was asked for.
    serve({ paymentMethod: null, paymentAccount: null, paymentReference: null })
    expect(await shown('Medio de pago')).toBe('No especificado')
  })

  it('Pagos of a credit purchase: those from payables, only with PAYABLES_READ', async () => {
    vi.stubEnv('VITE_FEATURE_PAYABLES', 'true')
    const stored = await callApiWithHandlers(FIRST)
    const serveCredited = () => server.use(
      http.get(apiUrl(`/companies/1${FIRST}`), () => ok({ ...stored, paymentCondition: 'CREDIT', dueDate: '2027-01-30', balance: '1950.00', paymentStatus: 'PARTIAL' })),
      http.get(apiUrl('/companies/1/payables/:id'), () => ok({ payments: [{
        id: 'pg', number: 'PAG-000001', amount: '1000.00', paymentDate: '2026-12-20', method: 'TRANSFER', reference: 'TR-1', notes: null,
        isrWithheld: '0.00', itbisWithheld: '0.00', net: '1000.00', withholding: null,
        createdBy: 'Ana Pérez', createdAt: '2026-12-20T14:00:00Z',
      }] })),
    )
    setup(`${FIRST}?tab=payments`, { permissions: [...ALL, 'PAYABLES_READ'] })
    serveCredited()
    expect(await screen.findByRole('cell', { name: 'PAG-000001' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver en Cuentas por pagar' }).getAttribute('href')).toBe(FIRST.replace('purchases', 'payables'))
    cleanup()
    setup(`${FIRST}?tab=payments`)
    serveCredited()
    expect(await screen.findByText(NO_PAYABLES_ACCESS)).toBeTruthy()
  })

  it('a draft carries its badge and "Editar" only with PURCHASES_UPDATE', async () => {
    setup(DRAFT)
    await screen.findByRole('heading', { name: 'CMP-000011 · Comercial La Duarte' })
    expect(screen.getAllByText('Borrador').length).toBeGreaterThan(0)
    expect(screen.getByRole('link', { name: 'Editar' }).getAttribute('href')).toBe(`${DRAFT}/edit`)
  })

  it('without PURCHASES_UPDATE there is no "Editar", not even on a draft', async () => {
    setup(DRAFT, { permissions: ['PURCHASES_READ'] })
    await screen.findByRole('heading', { name: 'CMP-000011 · Comercial La Duarte' })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
  })
})

describe('receptions', () => {
  /** CMP-000002: 5 × Cartucho de tinta and 20 × Papel bond A4, pending receipt. */
  const PENDING = purchasePath(1)
  const RECEPTIONS_URL = apiUrl(`/companies/1${PENDING}/receptions`)
  const getDialog = () => screen.getByRole('dialog', { name: 'Registrar recepción' })
  const quantityOf = (product: string) => within(getDialog()).getByLabelText(new RegExp(`^Cantidad recibida de ${product}`)) as HTMLInputElement
  const receiveProduct = async (product: string, quantity: string) => {
    await userEvent.clear(quantityOf(product))
    await userEvent.type(quantityOf(product), quantity)
  }
  const confirmNote = () => userEvent.click(within(getDialog()).getByRole('button', { name: 'Registrar recepción' }))
  const productRow = (name: string) => within(within(screen.getByRole('table', { name: 'Productos de la compra' })).getByRole('cell', { name }).closest('tr') as HTMLElement)
    .getAllByRole('cell').slice(1).map((td) => td.textContent)
  async function openPurchase(options?: Parameters<typeof setup>[1]) {
    const view = setup(`${PENDING}?tab=receptions`, options)
    await screen.findByRole('table', { name: 'Productos de la compra' })
    return view
  }

  it('a partial delivery and then the rest complete the purchase', async () => {
    await openPurchase()
    expect(screen.getByText(NO_RECEPTIONS)).toBeTruthy()
    expect(productRow('Cartucho de tinta')).toEqual(['5', '0', '5'])
    await userEvent.click(getButton('Registrar recepción'))
    // It proposes everything pending.
    expect([quantityOf('Cartucho de tinta').value, quantityOf('Papel bond A4').value]).toEqual(['5', '20'])
    await receiveProduct('Cartucho de tinta', '2')
    await receiveProduct('Papel bond A4', '0')
    await confirmNote()
    expect(await screen.findByText(/^Recepción RCP-000001 registrada\./)).toBeTruthy()
    await waitFor(() => expect(productRow('Cartucho de tinta')).toEqual(['5', '2', '3']))
    expect(screen.getByText('2 × Cartucho de tinta')).toBeTruthy()

    await userEvent.click(getButton('Registrar recepción'))
    expect([quantityOf('Cartucho de tinta').value, quantityOf('Papel bond A4').value]).toEqual(['3', '20'])
    await confirmNote()
    expect(await screen.findByText(/^Recepción RCP-000002 registrada\./)).toBeTruthy()
    await waitFor(() => expect(productRow('Papel bond A4')).toEqual(['20', '20', '0']))
    expect(screen.queryByRole('button', { name: 'Registrar recepción' })).toBeNull()
  })

  it('allows neither more than what is pending nor an empty reception', async () => {
    let calls = 0
    await openPurchase()
    server.use(http.post(RECEPTIONS_URL, () => { calls++ }))
    await userEvent.click(getButton('Registrar recepción'))
    await receiveProduct('Cartucho de tinta', '6')
    await confirmNote()
    expect(await screen.findByText('Supera lo pendiente: 5')).toBeTruthy()
    await receiveProduct('Cartucho de tinta', '0')
    await receiveProduct('Papel bond A4', '0')
    await confirmNote()
    expect(await screen.findByText(NOTHING_RECEIVED)).toBeTruthy()
    expect(calls).toBe(0)
  })

  it('without PURCHASES_UPDATE it is viewed, but not registered', async () => {
    await openPurchase({ permissions: ALL.filter((part) => part !== 'PURCHASES_UPDATE') })
    expect(screen.queryByRole('button', { name: 'Registrar recepción' })).toBeNull()
  })

  it('409: someone else received first; it warns and proposes what is left', async () => {
    await openPurchase()
    await userEvent.click(getButton('Registrar recepción'))
    const current = await callApi('GET', `${PENDING}/receptions`)
    const ink = (current.products as Json[]).find((product) => product.productName === 'Cartucho de tinta')
    const response = await fetch(RECEPTIONS_URL, {
      method: 'POST', headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify({
        receptionDate: '2026-12-10', notes: null, purchaseVersion: current.purchaseVersion, lines: [{ productId: ink?.productId, quantity: '4' }],
      }),
    })
    expect(response.status).toBe(201)
    await confirmNote()
    expect(await screen.findByText(RECEPTION_CHANGED)).toBeTruthy()
    await waitFor(() => expect(quantityOf('Cartucho de tinta').value).toBe('1'))
  })

  it('504: does not retry on its own; the manual retry uses the same key', async () => {
    const keys: (string | null)[] = []
    await openPurchase()
    server.use(http.post(RECEPTIONS_URL, ({ request }) => {
      keys.push(request.headers.get('Idempotency-Key'))
      return keys.length === 1 ? fail(504) : undefined
    }))
    await userEvent.click(getButton('Registrar recepción'))
    await confirmNote()
    expect(await screen.findByText(RECEPTION_UNCERTAIN)).toBeTruthy()
    expect(keys).toHaveLength(1)
    await userEvent.click(getButton('Reintentar'))
    expect(await screen.findByText(/^Recepción RCP-000001 registrada\./)).toBeTruthy()
    expect(keys).toHaveLength(2)
    expect(keys[1]).toBe(keys[0])
  })
})

describe('supplier notes', () => {
  /** CMP-000002: on credit, not received, 10,507.90 to pay. */
  const CREDIT = purchasePath(1)
  const getDialog = () => within(screen.getByRole('dialog', { name: NOTE_TITLE }))
  const getInput = (label: RegExp) => getDialog().getByLabelText(label) as HTMLInputElement
  const typeInto = async (label: RegExp, text: string) => {
    await userEvent.clear(getInput(label))
    await userEvent.type(getInput(label), text)
  }
  /** Without `itbis` the calculated one stays. */
  const fillForm = async ({ ncf = 'B0400000001', goods = '1000', itbis = '', reason = 'Mercancía dañada' } = {}) => {
    await typeInto(/^NCF/, ncf)
    await typeInto(/^Bienes/, goods)
    if (itbis) {
      await userEvent.selectOptions(getInput(/^Tasa de ITBIS/) as unknown as HTMLSelectElement, 'OTHER')
      await typeInto(/^ITBIS/, itbis)
    }
    await typeInto(/^Motivo/, reason)
  }
  const confirmNote = () => userEvent.click(getDialog().getByRole('button', { name: 'Registrar nota' }))
  const previewTexts = () => [...within(screen.getByLabelText('Resumen de la nota')).getAllByRole('definition')].map((element) => element.textContent)
  const noteRows = () => within(screen.getByRole('table', { name: 'Notas del proveedor' })).getAllByRole('row').slice(1)
    .map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))

  async function openPurchase(path: string, options?: Parameters<typeof setup>[1]) {
    const view = setup(`${path}?tab=notes`, options)
    await screen.findByText(NO_NOTES)
    return view
  }

  it('a credit one lowers the balance without moving money; a debit one raises it', async () => {
    await openPurchase(CREDIT)
    await userEvent.click(getButton(NOTE_TITLE))
    // Without goods received there is nothing to return.
    expect(getDialog().queryByText('Mercancía devuelta al proveedor')).toBeNull()
    await fillForm()
    expect(previewTexts()).toEqual(['RD$ 1,180.00', 'RD$ 9,327.90', 'RD$ 0.00'])
    expect(getDialog().queryByLabelText(/^Método/)).toBeNull()
    await confirmNote()
    expect(await screen.findByText('Nota NPR-000001 registrada.')).toBeTruthy()
    await waitFor(() => expect(noteRows()[0].slice(0, 3)).toEqual(['NPR-000001', 'Nota de crédito', 'B0400000001']))
    expect(noteRows()[0].slice(-2)).toEqual(['RD$ 1,180.00', '—'])
    await waitFor(() => expect(valueOf('Pendiente')).toBe('RD$ 9,327.90'))
    expect([valueOf('Total'), valueOf('Notas de crédito'), valueOf('Pagado')]).toEqual(['RD$ 10,507.90', '−RD$ 1,180.00', 'RD$ 0.00'])

    await userEvent.click(getButton(NOTE_TITLE))
    await userEvent.selectOptions(getInput(/^Tipo de nota/) as unknown as HTMLSelectElement, 'DEBIT')
    await fillForm({ ncf: 'B0300000001', goods: '100', reason: 'Diferencia de precio' })
    await confirmNote()
    expect(await screen.findByText('Nota NPR-000002 registrada.')).toBeTruthy()
    await waitFor(() => expect(valueOf('Pendiente')).toBe('RD$ 9,445.90'))
    expect(valueOf('Notas de débito')).toBe('+RD$ 118.00')
  })

  it('on a cash one the supplier returns the money, and what is returned leaves the stock', async () => {
    let sent: Json = {}
    await openPurchase(FIRST)
    server.use(http.post(apiUrl(`/companies/1${FIRST}/supplier-notes`), async ({ request }) => { sent = await request.clone().json() as Json }))
    await userEvent.click(getButton(NOTE_TITLE))
    await fillForm({ goods: '750' })
    await typeInto(/^Papel bond A4/, '11')
    expect(previewTexts()).toEqual(['RD$ 885.00', 'RD$ 0.00', 'RD$ 885.00'])
    await userEvent.selectOptions(getInput(/^Método/) as unknown as HTMLSelectElement, 'TRANSFER')
    await confirmNote()
    expect(await screen.findByText('Solo se pueden devolver 10')).toBeTruthy()
    expect(screen.getByText('Es obligatoria con transferencia o cheque')).toBeTruthy()
    await typeInto(/^Papel bond A4/, '3')
    await userEvent.selectOptions(getInput(/^Cuenta/) as unknown as HTMLSelectElement, accountIdOf(1, 'BANCO_POPULAR'))
    await typeInto(/^Referencia/, 'TRX-9')
    await confirmNote()
    expect(await screen.findByText('Nota NPR-000001 registrada.')).toBeTruthy()
    expect(sent).toMatchObject({
      goodsAmount: '750.00', itbis: '135.00', returned: [{ quantity: '3' }], paymentMethod: 'TRANSFER', paymentReference: 'TRX-9', purchaseVersion: 0,
    })
    await waitFor(() => expect(noteRows()[0].slice(-4)).toEqual(['3 × Papel bond A4', '—', 'RD$ 885.00', 'RD$ 885.00 recibidos']))
    await waitFor(() => expect(valueOf('Pagado')).toBe('RD$ 2,065.00'))
    await userEvent.click(getButton(NOTE_TITLE))
    expect(getDialog().getByText('Recibido y sin devolver: 7')).toBeTruthy()
  })

  it('validates the NCF, the ITBIS and that it does not exceed the operation', async () => {
    await openPurchase(CREDIT)
    await userEvent.click(getButton(NOTE_TITLE))
    await fillForm({ ncf: 'B0100000001', itbis: '200' })
    await confirmNote()
    expect(await screen.findByText(NCF_MESSAGES.CREDIT)).toBeTruthy()
    expect(screen.getByText(ITBIS_OVER_RATE)).toBeTruthy()
    await fillForm({ goods: '10000', itbis: '1800' })
    await confirmNote()
    expect(await screen.findByText('La nota supera lo que queda de la operación: RD$ 10,507.90')).toBeTruthy()
  })

  it('calculates the ITBIS from the rate and allows typing another amount', async () => {
    await openPurchase(CREDIT)
    await userEvent.click(getButton(NOTE_TITLE))
    const getRate = () => getInput(/^Tasa de ITBIS/) as unknown as HTMLSelectElement
    expect(getRate().value).toBe('18')
    expect(getInput(/^ITBIS/).disabled).toBe(true)
    await typeInto(/^Bienes/, '2000')
    expect(getInput(/^ITBIS/).value).toBe('360.00')
    await typeInto(/^Servicios/, '100')
    expect(getInput(/^ITBIS/).value).toBe('378.00')
    await userEvent.selectOptions(getRate(), '16')
    expect(getInput(/^ITBIS/).value).toBe('336.00')
    await userEvent.selectOptions(getRate(), 'OTHER')
    await typeInto(/^ITBIS/, '335.98')
    await typeInto(/^Bienes/, '1900')
    expect(getInput(/^ITBIS/).value).toBe('335.98')
    await userEvent.selectOptions(getRate(), '0')
    expect(previewTexts()[0]).toBe('RD$ 2,000.00')
  })

  it('409: keeps what was typed and uses the new balance', async () => {
    // The store notifies the screen later than the response: the retry cannot go out with the previous version.
    vi.spyOn(window, 'requestAnimationFrame').mockReturnValue(0)
    onTestFinished(() => { vi.restoreAllMocks() })
    await openPurchase(CREDIT)
    server.use(http.get(apiUrl(`/companies/1${CREDIT}/supplier-notes`), async () => { await delay(120) }))
    await userEvent.click(getButton(NOTE_TITLE))
    await fillForm()
    const response = await fetch(apiUrl(`/companies/1${CREDIT}/supplier-notes`), {
      method: 'POST', headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
      body: JSON.stringify({
        kind: 'CREDIT', ncf: 'B0400000009', noteDate: '2026-12-10', reason: 'Otra', goodsAmount: '100.00', purchaseVersion: 0,
      }),
    })
    expect(response.status).toBe(201)
    await confirmNote()
    expect(await screen.findByText(NOTE_CHANGED)).toBeTruthy()
    expect(getInput(/^NCF/).value).toBe('B0400000001')
    await waitFor(() => expect(previewTexts()[1]).toBe('RD$ 9,227.90'))
    await confirmNote()
    expect(await screen.findByText('Nota NPR-000002 registrada.')).toBeTruthy()
  })

  it('not on a draft, nor without NCF, nor without the edit permission', async () => {
    setup(`${DRAFT}?tab=notes`)
    expect(await screen.findByText(DRAFT_NOTES)).toBeTruthy()
    cleanup()
    const stored = await callApiWithHandlers(FIRST)
    setup(`${FIRST}?tab=notes`)
    server.use(http.get(apiUrl(`/companies/1${FIRST}`), () => ok({ ...stored, ncf: null })))
    expect(await screen.findByText(NOTES_WITHOUT_NCF)).toBeTruthy()
    cleanup()
    await openPurchase(CREDIT, { permissions: ALL.filter((part) => part !== 'PURCHASES_UPDATE') })
    expect(screen.queryByRole('button', { name: NOTE_TITLE })).toBeNull()
  })
})
