// @vitest-environment jsdom
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider, type InitialEntry } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { mockCategoryId } from '@/mocks/productCategories'
import { createProductsHandlers, resetProductsMock, setMockUnits } from '@/mocks/products'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { BARCODE_MESSAGE, PRICE_POSITIVE, SKU_MESSAGE } from '@/schemas/products'

/** Products and services screens on the real routes, with the menu (everything but SessionGate). */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
  vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetProductsMock()
  resetSuppliersMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'PRODUCTS_COST_READ', 'PRODUCTS_CREATE', 'PRODUCTS_UPDATE', 'SUPPLIERS_READ', 'INVENTORY_READ', 'COMPANY_READ']
const productPath = (index: number) => `/products/00000000-0000-4000-a000-0001${String(index).padStart(8, '0')}`
const supplierId = (index: number) => `00000000-0000-4000-8000-0001${String(index).padStart(8, '0')}`
const SERVICE = productPath(0)
const PAPER = productPath(3)
/** Out of stock: 0 in stock, with tracking. */
const LAPTOP = productPath(5)

type Json = Record<string, unknown>

function setup(entry: InitialEntry, { permissions = ALL, latencyMs = 0 } = {}) {
  const writes: Json[] = []
  const searches: URLSearchParams[] = []
  const captureRequest = async ({ request }: { request: Request }) => { writes.push(await request.clone().json() as Json) }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/products'), captureRequest),
    http.put(apiUrl('/companies/1/products/:id'), captureRequest),
    http.get(apiUrl('/companies/1/suppliers'), ({ request }) => { searches.push(new URL(request.url).searchParams) }),
    ...createProductsHandlers({ latencyMs }),
    ...createSuppliersHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, writes, searches }
}

/** Another session writes directly to the API. */
async function callApi(method: string, path: string, body?: Json): Promise<Json> {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }, body: body && JSON.stringify(body),
  })
  expect(response.ok).toBe(true)
  return (await response.json() as { data: Json }).data
}
const READ_ONLY = ['id', 'companyId', 'finalPrice', 'grossProfit', 'grossMargin', 'currentStock', 'inTransit', 'stockStatus', 'stockValue',
  'tracking', 'mainSupplierName', 'parentId', 'attributes', 'hasVariants', 'createdBy', 'createdAt', 'updatedAt']
async function editElsewhere(path: string, changes: Json) {
  const detail = await callApi('GET', path)
  const editable = Object.fromEntries(Object.entries(detail).filter(([key, value]) => value !== null && !READ_ONLY.includes(key)))
  await callApi('PUT', path, { ...editable, ...changes })
}

const getField = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const getSelect = (label: RegExp | string) => screen.getByLabelText(label) as HTMLSelectElement
const getButton = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
const optionsOf = (element: HTMLSelectElement) => [...element.options].map((option) => option.text)
const retypeText = async (label: RegExp, text: string) => {
  await userEvent.clear(getField(label))
  if (text) await userEvent.type(getField(label), text)
}
/** Value of a card or of a field in the record. */
const valueOf = (label: string) => screen.getByText(label, { selector: 'small' }).nextElementSibling?.textContent
const categoriesLoaded = () => waitFor(() => expect(getSelect(/^Categoría\*?$/).options.length).toBeGreaterThan(1))
const openNew = async (options?: Parameters<typeof setup>[1]) => {
  const view = setup('/products/new', options)
  await screen.findByRole('heading', { name: 'Nuevo artículo' })
  await categoriesLoaded()
  return view
}
const openEdit = async (path: string, options?: Parameters<typeof setup>[1]) => {
  const view = setup(`${path}/edit`, options)
  await screen.findByRole('heading', { name: 'Editar artículo' })
  await categoriesLoaded()
  return view
}

describe('list', () => {
  const rowOf = async (name: string) => (await screen.findByRole('cell', { name })).closest('tr') as HTMLElement
  const cellTexts = (row: HTMLElement) => within(row).getAllByRole('cell').slice(0, 8).map((td) => td.textContent)

  it('header, menu, indicators, filters and columns from the mockup', async () => {
    setup('/products')
    await screen.findByRole('table')
    expect(screen.getByRole('heading', { level: 1, name: 'Productos y servicios' })).toBeTruthy()
    expect(screen.getByText('Administra el catálogo de tu empresa.')).toBeTruthy()
    expect(screen.getByRole('navigation', { name: 'Ruta' }).textContent).toBe('Productos y servicios')
    const menu = screen.getAllByRole('link').map((element) => element.textContent)
    expect(menu.indexOf('Productos y servicios')).toBe(menu.indexOf('Proveedores') + 1)
    await waitFor(() => expect(valueOf('Total de artículos')).toBe('31'))
    expect(Number(valueOf('Productos físicos')) + Number(valueOf('Servicios'))).toBe(31)
    expect(valueOf('Stock bajo o agotado')).not.toBe('—')
    expect(optionsOf(getSelect('Tipo'))).toEqual(['Todos los tipos', 'Producto', 'Servicio'])
    expect(optionsOf(getSelect('Existencias'))).toEqual(['Todas las existencias', 'Disponible', 'En el mínimo', 'Stock bajo', 'Agotado'])
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(
      ['SKU', 'Artículo', 'Tipo', 'Costo', 'Precio sin ITBIS', 'Stock mínimo', 'Stock actual', 'Estado', 'Acciones'])
    expect(screen.queryByText('Datos de demostración')).toBeNull()
  })

  it('stock statuses with their color; without tracking, "—" and only "Activo"', async () => {
    setup('/products?q=PRO-00')
    expect(cellTexts(await rowOf('Papel bond A4')))
      .toEqual(['PRO-004', 'Papel bond A4', 'Producto', 'RD$ 250.00', 'RD$ 350.00', '20', '120', 'Activo · Disponible'])
    expect(cellTexts(await rowOf('Cartucho de tinta')).slice(5)).toEqual(['5', '3', 'Activo · Stock bajo'])
    expect(cellTexts(await rowOf('Computadora portátil')).slice(5)).toEqual(['2', '0', 'Activo · Agotado'])
    const colorOf = async (name: string) => within(await rowOf(name)).getAllByRole('cell')[6].querySelector('span')?.className
    expect(await colorOf('Papel bond A4')).toMatch(/ok/)
    expect(await colorOf('Cartucho de tinta')).toMatch(/low/)
    await userEvent.clear(screen.getByRole('searchbox'))
    await userEvent.type(screen.getByRole('searchbox'), 'administrativa')
    const service = await rowOf('Consultoría administrativa')
    expect(cellTexts(service).slice(5)).toEqual(['—', '—', 'Activo'])
    expect(await colorOf('Consultoría administrativa')).toMatch(/none/)
  })

  it('filters go in the URL, go back to the first page and are combined', async () => {
    const { router } = setup('/products?page=1&type=INVALIDO')
    await screen.findByRole('table')
    await userEvent.selectOptions(getSelect('Tipo'), 'Producto')
    await userEvent.selectOptions(getSelect('Existencias'), 'En el mínimo')
    expect(router.state.location.search).toBe('?type=PRODUCT&stockStatus=AT_MINIMUM')
    await waitFor(() => expect(screen.getAllByText(/· En el mínimo$/).length).toBe(screen.getAllByRole('row').length - 1))
    await userEvent.selectOptions(getSelect('Tipo'), 'Servicio')
    expect(await screen.findByText('No hay resultados.')).toBeTruthy()
  })

  it('empty; the summary with an error leaves "—" and does not prevent using the list', async () => {
    setup('/products')
    server.use(
      http.get(apiUrl('/companies/1/products'), () => ok({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
      http.get(apiUrl('/companies/1/products/summary'), () => fail(503)),
    )
    expect(await screen.findByText('Todavía no hay artículos registrados.')).toBeTruthy()
    expect(valueOf('Total de artículos')).toBe('—')
  })

  it('"Datos de demostración" only with the mock', async () => {
    vi.stubEnv('VITE_MOCK_PRODUCTS', 'true')
    setup('/products')
    expect(await screen.findByText('Datos de demostración')).toBeTruthy()
  })

  it('with only PRODUCTS_READ there is no "+ Nuevo artículo" or "Editar"', async () => {
    const { router } = setup('/products?q=cartucho', { permissions: ['PRODUCTS_READ'] })
    const row = await rowOf('Cartucho de tinta')
    expect(within(row).getByRole('link', { name: 'Ver ficha' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    expect(screen.queryByRole('link', { name: '+ Nuevo artículo' })).toBeNull()
    for (const path of ['/products/new', `${PAPER}/edit`]) {
      await act(() => router.navigate(path))
      expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
    }
  })

  it('without PRODUCTS_READ, "Sin acceso"; with the flag off there is no route or menu', async () => {
    setup('/products', { permissions: ['COMPANY_READ'] })
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Productos y servicios' })).toBeNull()
  })

  it.each(['/products', '/products/new', PAPER, `${PAPER}/edit`])('with the flag off %s does not exist', async (path) => {
    vi.stubEnv('VITE_FEATURE_PRODUCTS', 'false')
    setup(path)
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    expect(await screen.findByRole('link', { name: 'Proveedores' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Productos y servicios' })).toBeNull()
  })
})

describe('creation', () => {
  it('initial values and sections from the mockup', async () => {
    await openNew()
    expect(screen.getAllByRole('heading', { level: 3 }).map((element) => element.textContent))
      .toEqual(['Información general', 'Información financiera', 'Otras unidades', 'Control de inventario', 'Información comercial'])
    expect(screen.queryByText(/Administrar categorías/)).toBeNull()
    expect(getField('Existencia inicial').value).toBe('0')
    expect(getField(/^Stock mínimo/).value).toBe('5')
    expect(getField(/^Precio de venta/).value).toBe('')
    expect(getField('Controlar existencias').checked && getField('Disponible para ventas').checked && getField('Disponible para compras').checked).toBe(true)
    await userEvent.click(getField('Controlar existencias'))
    expect(screen.queryByLabelText(/^Stock mínimo/)).toBeNull()
  })

  it('an item is also sold by the box, with its own barcode', async () => {
    const { writes } = await openNew()
    await userEvent.type(getField(/^Nombre/), 'Refresco')
    await userEvent.type(getField(/^Precio de venta/), '50')
    await userEvent.type(getField('Código de barras'), '7460000009001')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Tecnología')
    await userEvent.click(getButton('Agregar unidad'))
    const box = within(screen.getByRole('group', { name: 'Otra unidad 1' }))
    expect((box.getByLabelText(/^Unidad/) as HTMLSelectElement).value).toBe('BOX')
    await userEvent.type(box.getByLabelText('Código de barras'), '7460000009001')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await box.findByText('Repite otro código de barras de este artículo')).toBeTruthy()
    expect(box.getByText('Debe ser una cantidad mayor que 0')).toBeTruthy()
    expect(writes).toHaveLength(0)

    await userEvent.type(box.getByLabelText(/^Cuántas contiene \(Unidad\)/), '12')
    await userEvent.clear(box.getByLabelText('Código de barras'))
    // The one another item already has.
    await userEvent.type(box.getByLabelText('Código de barras'), '7460000001000')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await box.findByText('Otro artículo de la empresa ya tiene este código de barras')).toBeTruthy()

    await userEvent.clear(box.getByLabelText('Código de barras'))
    await userEvent.type(box.getByLabelText('Código de barras'), '7460000009012')
    await userEvent.click(getButton('Guardar artículo'))
    await screen.findByText('Artículo registrado correctamente')
    expect(writes.at(-1)?.units).toEqual([{ unit: 'BOX', factor: '12', barcode: '7460000009012', forSale: true, forPurchase: true }])
  })

  it('the record shows the other units and the edit keeps them', async () => {
    resetProductsMock()
    setMockUnits(1, PAPER.replace('/products/', ''), [{ unit: 'BOX', factor: '10', barcode: '746B', forSale: true, forPurchase: false }])
    const { writes } = setup(PAPER)
    await screen.findByText('Caja de 10', { selector: 'small' })
    expect(valueOf('Caja de 10')).toBe('Se vende · 746B')
    cleanup()
    const edit = await openEdit(PAPER)
    await retypeText(/^Nombre/, 'Papel bond')
    await userEvent.click(getButton('Guardar cambios'))
    await waitFor(() => expect(edit.writes).toHaveLength(1))
    expect(edit.writes[0].units).toEqual([{ unit: 'BOX', factor: '10', barcode: '746B', forSale: true, forPurchase: false }])
    expect(writes).toHaveLength(0)
  })

  it('changing the type reloads categories and units and clears what does not apply', async () => {
    const { writes } = await openNew()
    await userEvent.type(getField(/^Nombre/), 'Asesoría')
    await userEvent.type(getField(/^Precio de venta/), '100')
    await userEvent.type(getField('Código de barras'), '746')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Tecnología')
    await userEvent.selectOptions(getSelect(/^Unidad de medida/), 'Caja')
    await userEvent.selectOptions(getSelect(/^Tipo de artículo/), 'Servicio')
    expect(optionsOf(getSelect(/^Categoría\*?$/)))
      .toEqual(['Seleccionar categoría', 'Consultoría', 'Mantenimiento', 'Otros', 'Servicios profesionales'])
    expect(optionsOf(getSelect(/^Unidad de medida/))).toEqual(['Servicio', 'Hora', 'Día', 'Mes', 'Proyecto'])
    expect([getSelect(/^Categoría\*?$/).value, getSelect(/^Unidad de medida/).value]).toEqual(['', 'SERVICE'])
    expect(screen.queryByLabelText('Código de barras')).toBeNull()
    expect(screen.queryByRole('heading', { name: 'Control de inventario' })).toBeNull()
    // "Otros" works for both types.
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Otros')
    await userEvent.selectOptions(getSelect(/^Tipo de artículo/), 'Producto')
    expect(getSelect(/^Categoría\*?$/).selectedOptions[0].text).toBe('Otros')
    expect(getField('Código de barras').value).toBe('')
    expect(getField('Controlar existencias').checked).toBe(true)
    expect(getField(/^Stock mínimo/).value).toBe('5')
    await userEvent.selectOptions(getSelect(/^Tipo de artículo/), 'Servicio')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText('Artículo registrado correctamente')).toBeTruthy()
    expect(writes).toEqual([{
      type: 'SERVICE', name: 'Asesoría', categoryId: mockCategoryId(1, 'OTHER'), unit: 'SERVICE', cost: '0.00', price: '100.00', taxRate: '18.00',
      trackInventory: false, status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
    }])
    expect(within(screen.getByRole('main')).queryByText('Existencias')).toBeNull()
  })

  it('live calculations and a below-cost warning', async () => {
    await openNew()
    const warning = 'El precio está por debajo del costo.'
    expect(valueOf('Margen bruto estimado')).toBe('—')
    await userEvent.type(getField(/^Costo de adquisición/), '250')
    expect(screen.queryByText(warning)).toBeNull()
    await userEvent.type(getField(/^Precio de venta/), '350')
    expect(screen.getByLabelText('Precio final').textContent).toBe('RD$ 413.00')
    expect(valueOf('Beneficio bruto unitario')).toBe('RD$ 100.00')
    expect(valueOf('Margen bruto estimado')).toBe('28.57%')
    await userEvent.selectOptions(getSelect(/^ITBIS\*?$/), 'Exento')
    expect(screen.getByLabelText('Precio final').textContent).toBe('RD$ 350.00')
    await retypeText(/^Precio de venta/, '200')
    expect(screen.getByText(warning)).toBeTruthy()
    expect(valueOf('Beneficio bruto unitario')).toBe('RD$ -50.00')
    expect(valueOf('Margen bruto estimado')).toBe('-25.00%')
  })

  it('validates before sending', async () => {
    const { writes } = await openNew()
    await retypeText(/^Stock mínimo/, '10')
    await userEvent.type(getField(/^Stock máximo/), '9')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText('Debe ser mayor o igual que el stock mínimo')).toBeTruthy()
    expect(screen.getAllByText('Es obligatorio')).toHaveLength(3)
    expect(writes).toHaveLength(0)
    // Giveaway price and codes with characters that cannot be searched or printed.
    await userEvent.type(getField(/^Precio de venta/), '0')
    await userEvent.type(getField('SKU'), 'PAP A4')
    await userEvent.type(getField('Código de barras'), '746#')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText(PRICE_POSITIVE)).toBeTruthy()
    expect(screen.getByText(SKU_MESSAGE)).toBeTruthy()
    expect(screen.getByText(BARCODE_MESSAGE)).toBeTruthy()
    expect(writes).toHaveLength(0)
  })

  it('quantity decimals: those from the settings if they can be read; if that fails, 2', async () => {
    server.use(http.get(apiUrl('/companies/1/settings'), () => fail(503)))
    const permissions = [...ALL, 'COMPANY_READ']
    await openNew({ permissions })
    await retypeText(/^Stock mínimo/, '1.255')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText('Debe tener como máximo 2 decimales')).toBeTruthy()
    cleanup()
    server.use(http.get(apiUrl('/companies/1/settings'), () => ok({ companyId: 1, general: { quantityDecimals: 3 } })))
    await openNew({ permissions })
    await retypeText(/^Stock mínimo/, '1.2555')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText('Debe tener como máximo 3 decimales')).toBeTruthy()
  })

  it('success: summary with the generated SKU, another item and "Ver artículos"', async () => {
    const { router, writes } = await openNew()
    await userEvent.type(getField(/^Nombre/), 'Grapadora')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Otros')
    await userEvent.type(getField(/^Precio de venta/), '1250.5')
    await retypeText(/^Existencia inicial/, '12.5')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText('Artículo registrado correctamente')).toBeTruthy()
    expect(writes[0]).toMatchObject({ initialStock: '12.5', minStock: '5', price: '1250.50' })
    expect(writes[0]).not.toHaveProperty('sku')
    expect(screen.getByText('PRO-032')).toBeTruthy()
    expect(screen.getByText('RD$ 1,475.59')).toBeTruthy()
    await userEvent.click(getButton('Registrar otro artículo'))
    expect(getField(/^Nombre/).value).toBe('')
    await userEvent.click(getButton('Cancelar'))
    await waitFor(() => expect(router.state.location.pathname).not.toBe('/products/new'))
  })

  it('409: error in the SKU; 400, 403 and 404 from the server; 504 with a single request', async () => {
    await openNew()
    await userEvent.type(getField(/^Nombre/), 'Grapadora')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Otros')
    await userEvent.type(getField(/^Precio de venta/), '10')
    await userEvent.type(getField('SKU'), 'pro-004')
    await userEvent.click(getButton('Guardar artículo'))
    expect(await screen.findByText('Ya existe un artículo con este SKU en la empresa.')).toBeTruthy()
    expect(getField('SKU').getAttribute('aria-invalid')).toBe('true')

    let calls = 0
    const respondWith = (response: () => Response) => server.use(http.post(apiUrl('/companies/1/products'), () => { calls++; return response() }))
    const saveProduct = () => userEvent.click(getButton('Guardar artículo'))
    respondWith(() => fail(400, 'Error de validación', 'trackInventory: Rechazado; barcode: Código repetido; otro: Desconocido'))
    await saveProduct()
    expect(await screen.findByText('Rechazado')).toBeTruthy()
    expect(screen.getByText('Código repetido')).toBeTruthy()
    expect(screen.getByText('Desconocido')).toBeTruthy()
    respondWith(() => fail(403))
    await saveProduct()
    expect(await screen.findByText('No tienes permiso para registrar artículos en esta empresa.')).toBeTruthy()
    respondWith(() => fail(404))
    await saveProduct()
    expect(await screen.findByText('El registro de artículos no está disponible en este momento.')).toBeTruthy()
    calls = 0
    respondWith(() => fail(504))
    await saveProduct()
    expect(await screen.findByText(/No pudimos confirmar si el artículo se registró/)).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(calls).toBe(1)
  })

  it('double submit: a single request', async () => {
    const { writes } = await openNew({ latencyMs: 30 })
    await userEvent.type(getField(/^Nombre/), 'Grapadora')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Otros')
    await userEvent.type(getField(/^Precio de venta/), '10')
    const form = getButton('Guardar artículo').closest('form') as HTMLFormElement
    act(() => { form.requestSubmit(); form.requestSubmit() })
    expect(await screen.findByText('Artículo registrado correctamente')).toBeTruthy()
    expect(writes).toHaveLength(1)
  })

  it('"Cancelar" with changes asks for confirmation and goes back to the list with its filters', async () => {
    const { router } = setup({ pathname: '/products/new', state: { from: '/products?type=SERVICE' } })
    await screen.findByRole('heading', { name: 'Nuevo artículo' })
  await categoriesLoaded()
    await userEvent.type(getField(/^Nombre/), 'X')
    await userEvent.click(getButton('Cancelar'))
    await userEvent.click(within(await screen.findByRole('dialog', { name: '¿Descartar los cambios?' })).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location).toMatchObject({ pathname: '/products', search: '?type=SERVICE' }))
  })
})

describe('main supplier', () => {
  const getPicker = () => getSelect('Proveedor principal')
  const fillRequired = async () => {
    await userEvent.type(getField(/^Nombre/), 'Grapadora')
    await userEvent.selectOptions(getSelect(/^Categoría\*?$/), 'Otros')
    await userEvent.type(getField(/^Precio de venta/), '10')
  }

  it('lists the active ones and searches on the server; Enter does not submit and the chosen one stays in view', async () => {
    const { writes, searches } = await openNew()
    await fillRequired()
    const search = await screen.findByRole('searchbox', { name: 'Buscar proveedor' })
    expect(Object.fromEntries(searches[0])).toEqual({ status: 'ACTIVE', size: '20' })
    expect(getPicker().options[0].text).toBe('Sin proveedor asignado')
    await userEvent.type(search, 'oficentro{Enter}')
    await waitFor(() => expect(optionsOf(getPicker())).toEqual(['Sin proveedor asignado', 'OfiCentro Dominicana']))
    expect(searches.at(-1)?.get('q')).toBe('oficentro')
    await userEvent.selectOptions(getPicker(), 'OfiCentro Dominicana')
    await userEvent.clear(search)
    await userEvent.type(search, 'zzzz')
    expect(await screen.findByText('Ningún proveedor activo coincide con la búsqueda.')).toBeTruthy()
    expect(getPicker().selectedOptions[0].text).toBe('OfiCentro Dominicana')
    expect(writes).toHaveLength(0)
    await userEvent.click(getButton('Guardar artículo'))
    await screen.findByText('Artículo registrado correctamente')
    expect(writes[0].mainSupplierId).toBe(supplierId(0))
  })

  it('if loading fails, the creation form works and it can be retried', async () => {
    let down = true
    const { writes } = await openNew()
    server.use(http.get(apiUrl('/companies/1/suppliers'), () => (down ? fail(503) : undefined)))
    // The first load may have completed earlier: it is searched again with the service down.
    await userEvent.type(await screen.findByRole('searchbox', { name: 'Buscar proveedor' }), 'ofi')
    expect(await screen.findByText(/No pudimos cargar los proveedores/)).toBeTruthy()
    down = false
    await userEvent.click(getButton('Reintentar'))
    await waitFor(() => expect(optionsOf(getPicker())).toContain('OfiCentro Dominicana'))
    await fillRequired()
    await userEvent.click(getButton('Guardar artículo'))
    await screen.findByText('Artículo registrado correctamente')
    expect(writes[0]).not.toHaveProperty('mainSupplierId')
  })

  it('on editing it keeps the current one: inactive, without permission or with the API down', async () => {
    const inactive = supplierId(8)
    const saveAndCheck = async (writes: Json[]) => {
      await userEvent.type(getField(/^Nombre/), 'X')
      await userEvent.click(getButton('Guardar cambios'))
      await screen.findByText('Cambios guardados')
      expect(writes.at(-1)?.mainSupplierId).toBe(inactive)
      cleanup()
    }
    server.use(...createProductsHandlers({ latencyMs: 0 }))
    await editElsewhere(PAPER, { mainSupplierId: inactive })
    const { writes } = await openEdit(PAPER)
    await waitFor(() => expect(getPicker().selectedOptions[0].text).toMatch(/ \(inactivo\)$/))
    await saveAndCheck(writes)

    const withoutPermission = await openEdit(PAPER, { permissions: ALL.filter((part) => part !== 'SUPPLIERS_READ') })
    expect(getPicker().disabled).toBe(true)
    expect(getPicker().selectedOptions[0].text).toBe('Proveedor actual')
    expect(screen.getByText('No tienes permiso para consultar los proveedores.')).toBeTruthy()
    expect(withoutPermission.searches).toHaveLength(0)
    await saveAndCheck(withoutPermission.writes)

    const down = setup(`${PAPER}/edit`)
    server.use(http.get(apiUrl('/companies/1/suppliers'), () => fail(503)), http.get(apiUrl('/companies/1/suppliers/:id'), () => fail(503)))
    await screen.findByRole('heading', { name: 'Editar artículo' })
    expect(await screen.findByText(/No pudimos cargar los proveedores/)).toBeTruthy()
    expect(getPicker().value).toBe(inactive)
    await saveAndCheck(down.writes)
  })
})

describe('editing', () => {
  it('preloads; type and stock locked; without changes it is not saved', async () => {
    const { writes, router } = await openEdit(PAPER)
    expect([getField(/^Nombre/).value, getField('SKU').value, getField(/^Precio de venta/).value]).toEqual(['Papel bond A4', 'PRO-004', '350.00'])
    expect(getSelect(/^Categoría\*?$/).selectedOptions[0].text).toBe('Materiales de oficina')
    expect(getSelect(/^Tipo de artículo/).disabled).toBe(true)
    expect(screen.queryByLabelText('Existencia inicial')).toBeNull()
    expect([getField('Existencia actual').value, getField('Existencia actual').readOnly]).toEqual(['120', true])
    expect(screen.getByText('Solo cambia con movimientos de inventario.')).toBeTruthy()
    expect(getField('Controlar existencias').disabled && getField('Controlar existencias').checked).toBe(true)
    expect(getButton('Guardar cambios').disabled).toBe(true)
    await retypeText(/^Precio de venta/, '400')
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Cambios guardados')).toBeTruthy()
    expect(router.state.location.pathname).toBe(PAPER)
    expect(writes).toEqual([{
      type: 'PRODUCT', name: 'Papel bond A4', sku: 'PRO-004', categoryId: mockCategoryId(1, 'OFFICE_SUPPLIES'), unit: 'PACKAGE', cost: '250.00',
      price: '400.00', taxRate: '18.00', trackInventory: true, tracking: 'NONE', minStock: '20', status: 'ACTIVE', availableForSale: true,
      availableForPurchase: true, version: 0,
    }])
    expect(valueOf('Precio final')).toBe('RD$ 472.00')
  })

  it('without stock, tracking can be turned off', async () => {
    const { writes } = await openEdit(LAPTOP)
    await userEvent.click(getField('Controlar existencias'))
    await userEvent.click(getButton('Guardar cambios'))
    await screen.findByText('Cambios guardados')
    expect(writes[0].trackInventory).toBe(false)
    expect(writes[0]).not.toHaveProperty('minStock')
  })

  it('409 by SKU: error in the field, without a version notice', async () => {
    await openEdit(PAPER)
    await retypeText(/^SKU/, 'PRO-005')
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Ya existe un artículo con este SKU en la empresa.')).toBeTruthy()
    expect(getField('SKU').getAttribute('aria-invalid')).toBe('true')
    expect(screen.queryByText(/Otro usuario modificó/)).toBeNull()
  })

  it('409 by version: the current one can be loaded and saved', async () => {
    const { writes } = await openEdit(PAPER)
    await editElsewhere(PAPER, { name: 'Cambio ajeno' })
    await retypeText(/^Nombre/, 'Mi cambio')
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Otro usuario modificó este registro mientras lo editabas.')).toBeTruthy()
    expect(getField(/^Nombre/).value).toBe('Mi cambio')
    await userEvent.click(getButton('Cargar la versión actual'))
    expect(getField(/^Nombre/).value).toBe('Cambio ajeno')
    await retypeText(/^Nombre/, 'Definitivo')
    await userEvent.click(getButton('Guardar cambios'))
    await screen.findByText('Cambios guardados')
    expect(writes.at(-1)).toMatchObject({ name: 'Definitivo', version: 1 })
  })

  it('504 with a single request and a link to the detail page; 404: does not exist', async () => {
    await openEdit(PAPER)
    await userEvent.type(getField(/^Nombre/), 'X')
    let calls = 0
    server.use(http.put(apiUrl(`/companies/1${PAPER}`), () => { calls++; return fail(504) }))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText(/No pudimos confirmar si se guardó/)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver ficha' }).getAttribute('href')).toBe(PAPER)
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(calls).toBe(1)
    server.use(http.put(apiUrl(`/companies/1${PAPER}`), () => fail(404)))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Este artículo no existe o ya no está disponible.')).toBeTruthy()
  })
})

describe('detail page', () => {
  const tabNames = () => within(screen.getByRole('group', { name: 'Ficha del artículo' })).getAllByRole('button').map((element) => element.textContent)

  it('shows the amounts the server returns, without recalculating them', async () => {
    const detail = { finalPrice: '999.99', grossProfit: '-1234.50', grossMargin: '-7.77' }
    setup(PAPER)
    server.use(http.get(apiUrl(`/companies/1${PAPER}`), async () => ok({
      id: 'p', companyId: 1, version: 0, type: 'PRODUCT', name: 'Papel', sku: 'PRO-1', categoryId: null, brandId: null, barcode: null, unit: 'BOX',
      description: null, cost: '1.00', price: '2.00', taxRate: '16.00', trackInventory: false, minStock: null, maxStock: null,
      location: null, mainSupplierId: null, mainSupplierName: null, status: 'INACTIVE', availableForSale: true,
      availableForPurchase: false, currentStock: null, stockStatus: null, stockValue: null, createdBy: 'u', createdAt: null,
      updatedAt: null, parentId: null, attributes: [], hasVariants: false, units: [], ...detail,
    })))
    expect(await screen.findByRole('heading', { level: 2, name: 'Papel' })).toBeTruthy()
    expect(screen.getByText('PRO-1 · Sin categoría · Inactivo')).toBeTruthy()
    const fields = [...document.querySelectorAll('article small')].map((element) => [element.textContent, element.nextElementSibling?.textContent])
    expect(fields).toEqual([
      ['Tipo', 'Producto'], ['Categoría', '—'], ['Marca', '—'], ['Costo', 'RD$ 1.00'], ['Precio sin ITBIS', 'RD$ 2.00'], ['ITBIS', 'Gravado — 16%'],
      ['Precio final', 'RD$ 999.99'], ['Beneficio bruto', 'RD$ -1,234.50'], ['Margen bruto', '-7.77%'], ['Unidad', 'Caja'],
      ['Código de barras', '—'], ['Descripción', '—'], ['Disponible para ventas', 'Sí'], ['Disponible para compras', 'No'],
    ])
    await userEvent.click(getButton('Inventario'))
    expect(screen.getByText('Este artículo no controla existencias.')).toBeTruthy()
  })

  it('tabs in the URL; "Volver al listado" keeps the filters', async () => {
    const { router } = setup({ pathname: PAPER, search: '?tab=inventory', state: { from: '/products?q=papel' } })
    await screen.findByRole('heading', { level: 2, name: 'Papel bond A4' })
    expect(tabNames()).toEqual(['Información', 'Proveedores', 'Inventario', 'Movimientos', 'Kardex'])
    expect([valueOf('Existencias'), valueOf('Stock mínimo'), valueOf('Stock máximo'), valueOf('Estado de stock'), valueOf('Valor del inventario')])
      .toEqual(['120', '20', '—', 'Disponible', 'RD$ 30,000.00'])
    await userEvent.click(getButton('Movimientos'))
    expect(router.state.location.search).toBe('?tab=history')
    const initial = (await screen.findByRole('cell', { name: 'Existencia inicial' })).closest('tr') as HTMLElement
    expect(within(initial).getAllByRole('cell').slice(1).map((td) => td.textContent)).toEqual(['Existencia inicial', '—', '+120', '120'])
    await userEvent.click(getButton('Proveedores'))
    expect(screen.getByText('Sin proveedor asignado.')).toBeTruthy()
    await userEvent.click(screen.getByRole('link', { name: 'Volver al listado' }))
    await waitFor(() => expect(router.state.location.search).toBe('?q=papel'))
  })

  it('history: signed entries and exits; the document is linked only if it can be opened', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
    const movements = [
      { id: 'd', kind: 'CUSTOMER_RETURN', quantity: '1', stockAfter: '1008.5', missing: null, documentId: 'f1', documentNumber: 'FAC-000007', occurredAt: '2026-12-23T14:00:00Z', lots: [] },
      { id: 'c', kind: 'SALE', quantity: '-2.5', stockAfter: '1007.5', missing: '1.5', documentId: 'f1', documentNumber: 'FAC-000007', occurredAt: '2026-12-22T14:00:00Z', lots: [] },
      { id: 'b', kind: 'PURCHASE', quantity: '1000', stockAfter: '1010', missing: null, documentId: 'p1', documentNumber: 'CMP-000003', occurredAt: '2026-12-21T14:00:00Z', lots: [] },
      { id: 'a', kind: 'OPENING', quantity: '10', stockAfter: '10', missing: null, documentId: null, documentNumber: null, occurredAt: '2026-12-20T14:00:00Z', lots: [] },
    ]
    const findShow = async (permissions: string[]) => {
      setup(`${PAPER}?tab=history`, { permissions })
      server.use(http.get(apiUrl(`/companies/1${PAPER}/stock-movements`), () => ok({ items: movements, page: 0, size: 20, totalElements: 4, totalPages: 1 })))
      const table = await screen.findByRole('table', { name: 'Historial de existencias' })
      await within(table).findByRole('cell', { name: /^Venta facturada/ })
      return table
    }
    let table = await findShow([...ALL, 'PURCHASES_READ', 'INVOICES_READ'])
    expect(within(table).getAllByRole('row').slice(1).map((row) => within(row).getAllByRole('cell').slice(1).map((td) => td.textContent))).toEqual([
      ['Devolución de venta', 'FAC-000007', '+1', '1,008.5'],
      ['Venta facturada Faltaron 1.5: corrígelo con un conteo.', 'FAC-000007', '−2.5', '1,007.5'],
      ['Compra recibida', 'CMP-000003', '+1,000', '1,010'],
      ['Saldo al activar el historial', '—', '+10', '10'],
    ])
    expect(within(table).getAllByRole('link').map((element) => element.getAttribute('href'))).toEqual(['/invoices/f1', '/invoices/f1', '/purchases/p1'])
    cleanup()
    table = await findShow(ALL)
    expect(within(table).queryByRole('link')).toBeNull()
    expect(within(table).getByText('CMP-000003')).toBeTruthy()
  })

  it('without INVENTORY_READ there is no "Historial" or "Kardex", not through the URL either', async () => {
    setup(`${PAPER}?tab=history`, { permissions: ALL.filter((part) => part !== 'INVENTORY_READ') })
    await screen.findByRole('heading', { level: 2, name: 'Papel bond A4' })
    expect(tabNames()).toEqual(['Información', 'Proveedores', 'Inventario'])
  })

  it('a service has no "Inventario" or "Historial", not through the URL either', async () => {
    setup(`${SERVICE}?tab=inventory`)
    await screen.findByRole('heading', { level: 2, name: 'Consultoría administrativa' })
    expect(tabNames()).toEqual(['Información', 'Proveedores'])
    expect(getButton('Información').getAttribute('aria-pressed')).toBe('true')
  })

  it('without PRODUCTS_COST_READ (BILLER, CASHIER) there is no cost, profit, margin or stock value', async () => {
    setup('/products', { permissions: ['PRODUCTS_READ'] })
    await screen.findByRole('table')
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(
      ['SKU', 'Artículo', 'Tipo', 'Precio sin ITBIS', 'Stock mínimo', 'Stock actual', 'Estado', 'Acciones'])
    cleanup()
    setup(PAPER, { permissions: ['PRODUCTS_READ'] })
    await screen.findByRole('heading', { level: 2, name: 'Papel bond A4' })
    expect(screen.getByText('Precio final')).toBeTruthy()
    for (const label of ['Costo', 'Beneficio bruto', 'Margen bruto']) expect(screen.queryByText(label)).toBeNull()
    await userEvent.click(getButton('Inventario'))
    expect(within(screen.getByRole('main')).getByText('Existencias')).toBeTruthy()
    expect(screen.queryByText('Valor del inventario')).toBeNull()
  })

  it('the supplier is linked with SUPPLIERS_READ; without it there is no tab, not through the URL either', async () => {
    server.use(...createProductsHandlers({ latencyMs: 0 }))
    await editElsewhere(PAPER, { mainSupplierId: supplierId(0) })
    setup(`${PAPER}?tab=suppliers`)
    expect((await screen.findByRole('link', { name: 'OfiCentro Dominicana' })).getAttribute('href')).toBe(`/suppliers/${supplierId(0)}`)
    cleanup()
    setup(`${PAPER}?tab=suppliers`, { permissions: ['PRODUCTS_READ', 'INVENTORY_READ'] })
    await screen.findByRole('heading', { level: 2, name: 'Papel bond A4' })
    expect(tabNames()).toEqual(['Información', 'Inventario', 'Movimientos', 'Kardex'])
    expect(getButton('Información').getAttribute('aria-pressed')).toBe('true')
  })

  it('404', async () => {
    setup('/products/otro-id')
    expect(await screen.findByText('Este artículo no existe o ya no está disponible.')).toBeTruthy()
  })
})
