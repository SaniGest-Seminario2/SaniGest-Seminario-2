// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { addMockPriceList, assignMockPriceList, findMockListPrices } from '@/mocks/priceLists'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { parseItem, toItemDraft } from '@/schemas/priceLists'
import { describePrice, describeValidity } from '@/services/products/priceLists'
import { FILE_LABEL } from '@/constants/dataImport'
import { writeXlsx, XLSX_TYPE } from '@/shared/lib/xlsx/writeXlsx'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { tokenReceived } from '@/store/slices/authSlice'
import { makeStore } from '@/store/store'
import { routes } from '@/test/routes'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import type { PriceListInput, PriceListItem } from '@/types/priceLists'

/** Price lists: their screen, the customer's record and the price of the invoice form. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  for (const feature of ['PRODUCTS', 'CUSTOMERS', 'INVOICES']) vi.stubEnv(`VITE_FEATURE_${feature}`, 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetProductsMock()
  resetCustomersMock()
  resetInvoicesMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'PRODUCTS_UPDATE', 'CUSTOMERS_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'COMPANY_READ']
/** Computadora portátil, at RD$ 42,000.00. */
const LAPTOP = '00000000-0000-4000-a000-000100000005'
const CUSTOMER = '00000000-0000-4000-9000-000100000002'
const TEN_PERCENT_FROM_TEN: PriceListInput = {
  name: 'Corporativos', active: true, customerCategories: [], items: [{ productId: LAPTOP, percent: '-10.00', minQuantity: '10' }],
}

function setup(path: string, permissions = ALL) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createProductsHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }), ...createInvoicesHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const dialog = () => within(screen.getByRole('dialog'))
const click = async (name: string) => userEvent.click(await screen.findByRole('button', { name }))
const cellsOf = async (table: string) => (await within(await screen.findByRole('table', { name: table })).findAllByRole('row')).slice(1)
  .map((row) => within(row).getAllByRole('cell').map((cell) => cell.textContent))

describe('a price of a list', () => {
  const draft = { ...toItemDraft(), productId: LAPTOP, productName: 'Computadora portátil' }
  const saved = { productId: LAPTOP, productName: 'Computadora portátil', productSku: null, categoryId: null, fixedPrice: null, percent: '-10.00', minQuantity: null }

  it('is stored with the sign of its type, and without a minimum if it is zero', () => {
    expect(parseItem({ ...draft, amount: '10', minQuantity: '0' }, [])).toEqual({ item: saved })
    expect(parseItem({ ...draft, kind: 'INCREASE', amount: '5', minQuantity: '3' }, [])).toEqual({ item: { ...saved, percent: '5.00', minQuantity: '3' } })
    expect(parseItem({ ...draft, kind: 'FIXED', amount: '40,000' }, [])).toEqual({ item: { ...saved, percent: null, fixedPrice: '40000.00' } })
  })

  it('says what is missing, what is out of range and what is repeated', () => {
    expect(parseItem(toItemDraft(), [])).toEqual({ problems: { productId: 'Es obligatorio', amount: 'Es obligatorio' } })
    expect(parseItem({ ...draft, amount: '101' }, [])).toEqual({ problems: { amount: 'Debe ser mayor que 0 y hasta 100' } })
    expect(parseItem({ ...draft, amount: '20' }, [saved])).toEqual({ problems: { minQuantity: 'Ya hay un precio para lo mismo desde esa cantidad' } })
  })

  it('is described in words', () => {
    const describeOf = (changes: Partial<PriceListItem>) => describePrice({ ...saved, ...changes })
    expect([describeOf({}), describeOf({ percent: '12.50' }), describeOf({ percent: '0.00' }), describeOf({ percent: null, fixedPrice: '500.00' })])
      .toEqual(['10% menos', '12.5% más', 'Precio del catálogo', 'RD$ 500.00'])
    expect(describeValidity({ validFrom: null, validTo: null })).toBe('Siempre')
    expect(describeValidity({ validFrom: '2026-12-01', validTo: '2026-12-31' })).toBe('Del 01/12/2026 al 31/12/2026')
  })
})

describe('the screen', () => {
  it('creates a list for the wholesale customers, with a discount from ten units', async () => {
    setup('/products')
    await userEvent.click(await screen.findByRole('link', { name: 'Listas de precios' }))
    await screen.findByText(/Todavía no hay listas de precios/)
    await userEvent.click(screen.getByRole('link', { name: '+ Nueva lista' }))

    await userEvent.type(await screen.findByLabelText(/^Nombre/), 'Mayoristas')
    await userEvent.click(screen.getByRole('checkbox', { name: 'Mayorista' }))
    await waitFor(() => expect(screen.getByRole('button', { name: '+ Agregar precio' })).toHaveProperty('disabled', false))
    await click('+ Agregar precio')
    await userEvent.selectOptions(dialog().getByLabelText('Para'), 'Una categoría')
    await userEvent.selectOptions(dialog().getByLabelText(/^Categoría/), 'Tecnología')
    await userEvent.type(dialog().getByLabelText(/^Porcentaje/), '10')
    await userEvent.type(dialog().getByLabelText(/^Desde qué cantidad/), '10')
    await userEvent.click(dialog().getByRole('button', { name: 'Agregar a la lista' }))
    expect((await cellsOf('Precios'))[0].slice(0, 3)).toEqual(['Categoría Tecnología', '10', '10% menos'])
    await click('Guardar lista')

    await screen.findByText('Cambios guardados')
    await waitFor(async () => expect((await cellsOf('Listas de precios'))[0]?.slice(0, 5)).toEqual(['Mayoristas', 'Mayorista', 'Siempre', '1', 'Activa']))
  })

  it('shows next to its field what the server rejects', async () => {
    addMockPriceList(1, { ...TEN_PERCENT_FROM_TEN, customerCategories: ['WHOLESALE'] })
    setup('/products/price-lists/new')
    await userEvent.type(await screen.findByLabelText(/^Nombre/), 'corporativos')
    await userEvent.click(screen.getByRole('checkbox', { name: 'Mayorista' }))
    await click('Guardar lista')
    await screen.findByText('Ya hay una lista de precios con ese nombre')
    expect(screen.getByText('Otra lista de precios ya tiene esta categoría de clientes')).toBeTruthy()
  })

  it('edits a list, and warns if someone changed it meanwhile', async () => {
    const list = addMockPriceList(1, TEN_PERCENT_FROM_TEN)
    setup(`/products/price-lists/${list.id}`)
    expect((await cellsOf('Precios'))[0][0]).toContain('Computadora portátil')
    await click('Editar')
    const percent = dialog().getByLabelText(/^Porcentaje/)
    expect(percent).toHaveProperty('value', '10.00')
    await userEvent.clear(percent)
    await userEvent.type(percent, '15')
    await userEvent.click(dialog().getByRole('button', { name: 'Agregar a la lista' }))
    server.use(http.put(apiUrl(`/companies/1/price-lists/${list.id}`), () =>
      new Response(JSON.stringify({ success: false, message: 'x', data: null }), { status: 409, headers: { 'Content-Type': 'application/json' } }), { once: true }))
    await click('Guardar lista')
    await screen.findByText(/Alguien cambió la lista/)
    await click('Guardar lista')
    await screen.findByText('Cambios guardados')
    assignMockPriceList(1, CUSTOMER, list.id)
    expect(findMockListPrices(1, { customerId: CUSTOMER, date: '2026-12-01', lines: [{ productId: LAPTOP, quantity: '10' }] })[0].unitPrice).toBe('35700.00')
  })

  it('is only read without the permission to change products', async () => {
    const list = addMockPriceList(1, TEN_PERCENT_FROM_TEN)
    setup(`/products/price-lists/${list.id}`, ['PRODUCTS_READ', 'COMPANY_READ'])
    expect(await screen.findByLabelText(/^Nombre/)).toHaveProperty('disabled', true)
    expect(screen.queryByRole('button', { name: 'Guardar lista' })).toBeNull()
    expect(screen.queryByRole('button', { name: '+ Agregar precio' })).toBeNull()
  })
})

describe('importing prices from Excel', () => {
  it('adds the new ones and replaces the ones for the same thing', async () => {
    const list = addMockPriceList(1, TEN_PERCENT_FROM_TEN)
    const sku = list.items[0].productSku as string
    setup(`/products/price-lists/${list.id}`)
    await userEvent.click(await screen.findByRole('link', { name: 'Importar precios desde Excel' }))
    await screen.findByRole('heading', { name: 'Importar precios de Corporativos' })
    const file = new File([writeXlsx([{
      name: 'Precios', columns: ['SKU', 'Categoría', 'Porcentaje', 'Desde qué cantidad'].map((header) => ({ header, width: 10 })),
      rows: [[sku, '', '-15', '10'], ['', 'Tecnología', '-3', ''], ['NO-EXISTE', '', '-1', '']],
    }])], 'precios.xlsx', { type: XLSX_TYPE })
    await userEvent.upload(screen.getByLabelText(FILE_LABEL), file)
    await click('Importar 2 precios')
    await screen.findByRole('link', { name: 'Ver precios' })
    const [laptop] = findMockListPrices(1, { customerId: CUSTOMER, date: '2026-12-01', lines: [{ productId: LAPTOP, quantity: '10' }] })
    expect(laptop).toBeUndefined()
    assignMockPriceList(1, CUSTOMER, list.id)
    const priceFrom = (quantity: string) => findMockListPrices(1, { customerId: CUSTOMER, date: '2026-12-01', lines: [{ productId: LAPTOP, quantity }] })[0].unitPrice
    expect([priceFrom('10'), priceFrom('1')]).toEqual(['35700.00', '40740.00'])
  })
})

describe("the customer's record", () => {
  it('assigns a list, which goes before the one of their category', async () => {
    addMockPriceList(1, { ...TEN_PERCENT_FROM_TEN, name: 'De todos', customerCategories: ['REGULAR', 'FREQUENT', 'WHOLESALE', 'CORPORATE'] })
    addMockPriceList(1, TEN_PERCENT_FROM_TEN)
    setup(`/customers/${CUSTOMER}`)
    await screen.findByText(/De todos \(por su categoría\)/)
    await click('Cambiar lista de precios')
    await userEvent.selectOptions(dialog().getByLabelText(/^Lista de precios/), 'Corporativos')
    await userEvent.click(dialog().getByRole('button', { name: 'Guardar' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await waitFor(() => expect(screen.queryByText(/por su categoría/)).toBeNull())
    expect(screen.getByText(/Corporativos/)).toBeTruthy()
  })
})

describe('a price changed by hand', () => {
  const OVERRIDE = [...ALL, 'PRICES_OVERRIDE']
  const priceField = () => screen.getByLabelText<HTMLInputElement>(/^Precio unitario/)
  async function pickLaptop() {
    const customer = await screen.findByLabelText<HTMLSelectElement>(/^Cliente/)
    await waitFor(() => expect(customer.options.length).toBeGreaterThan(1))
    await userEvent.selectOptions(customer, CUSTOMER)
    const item = screen.getByLabelText<HTMLSelectElement>(/^Producto o servicio/)
    await waitFor(() => expect([...item.options].map(({ value }) => value)).toContain(LAPTOP))
    await userEvent.selectOptions(item, LAPTOP)
    await waitFor(() => expect(priceField().value).toBe('42,000.00'))
  }

  it('is kept with the normal one, which can be recovered', async () => {
    const router = setup('/invoices/new', OVERRIDE)
    await pickLaptop()
    await userEvent.clear(priceField())
    await userEvent.type(priceField(), '30000')
    await screen.findByText('Precio cambiado a mano. El normal es RD$ 42,000.00.')
    expect(screen.getByText('Se vende a RD$ 30,000.00 sin ITBIS, por debajo del costo (RD$ 32,000.00).')).toBeTruthy()
    await click('Volver al precio normal')
    expect(priceField().value).toBe('42,000.00')
    expect(screen.queryByText(/por debajo del costo/)).toBeNull()

    await userEvent.clear(priceField())
    await userEvent.type(priceField(), '40000')
    await click('Guardar borrador')
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/invoices\/(?!new)/))
    await screen.findByText('Cambiado a mano; era RD$ 42,000.00')
  })

  it('needs its permission', async () => {
    setup('/invoices/new')
    await pickLaptop()
    expect(priceField().disabled).toBe(true)
    expect(screen.getByText('Precio del catálogo. Para rebajarlo, usa el descuento.')).toBeTruthy()
  })
})

describe('the invoice', () => {
  it('takes the price of the list from the quantity it asks for, and says which one it is', async () => {
    assignMockPriceList(1, CUSTOMER, addMockPriceList(1, TEN_PERCENT_FROM_TEN).id)
    setup('/invoices/new')
    const customer = await screen.findByLabelText<HTMLSelectElement>(/^Cliente/)
    await waitFor(() => expect(customer.options.length).toBeGreaterThan(1))
    await userEvent.selectOptions(customer, CUSTOMER)
    const item = screen.getByLabelText<HTMLSelectElement>(/^Producto o servicio/)
    await waitFor(() => expect([...item.options].map(({ value }) => value)).toContain(LAPTOP))
    await userEvent.selectOptions(item, LAPTOP)
    const price = () => screen.getByLabelText<HTMLInputElement>(/^Precio unitario/).value
    const quantity = screen.getByLabelText(/^Cantidad/)
    await userEvent.clear(quantity)
    await userEvent.type(quantity, '9')
    await waitFor(() => expect(price()).toBe('42,000.00'))
    await userEvent.clear(quantity)
    await userEvent.type(quantity, '10')
    await waitFor(() => expect(price()).toBe('37,800.00'))
    expect(screen.getByText(/Precio de la lista Corporativos/)).toBeTruthy()
  })
})
