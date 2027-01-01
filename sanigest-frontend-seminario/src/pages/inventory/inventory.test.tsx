// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { mockCategoryId } from '@/mocks/productCategories'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createPurchasesHandlers, resetPurchasesMock } from '@/mocks/purchases'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import type { Warehouse } from '@/types/warehouses'

/** Stock by warehouse and warehouses, and the documents that use them, on the real routes. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  for (const flag of ['PRODUCTS', 'INVOICES', 'PURCHASES', 'SUPPLIERS']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetInvoicesMock()
  resetCustomersMock()
  resetPurchasesMock()
  resetSuppliersMock()
  resetProductsMock()
  resetMovementsMock()
  localStorage.clear()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = [
  'PRODUCTS_READ', 'INVENTORY_READ', 'INVENTORY_MANAGE', 'COMPANY_READ', 'CUSTOMERS_READ', 'CUSTOMERS_CREATE', 'SUPPLIERS_READ',
  'INVOICES_READ', 'INVOICES_CREATE', 'PURCHASES_READ', 'PURCHASES_CREATE', 'PURCHASES_UPDATE',
]
/** Papel bond A4: 120 in total. */
const PAPER_ID = '00000000-0000-4000-a000-000100000003'
/** Archivador esencial: 40 in total. */
const BINDER_ID = '00000000-0000-4000-a000-000100000006'
/** Cartucho de tinta: 3 in total. */
const INK_ID = '00000000-0000-4000-a000-000100000004'
const BINDER_CODE = '7460000001000'
const MAIN = 'Almacén principal'
const BRANCH = 'Sucursal Naco'

type Json = Record<string, unknown>

async function callApi<T>(method: string, path: string, body?: Json): Promise<T> {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() }, body: JSON.stringify(body),
  })
  expect(response.ok).toBe(true)
  return (await response.json() as { data: T }).data
}

/** @param branch units in a second warehouse, by product; without it there is only one warehouse */
async function setup(entry: string, { permissions = ALL, branch }: { permissions?: string[]; branch?: Record<string, string> } = {}) {
  const sent: { path: string; body: Json }[] = []
  const handlers = [
    ...createInvoicesHandlers({ latencyMs: 0 }), ...createPurchasesHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }), ...createProductsHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
  ]
  server.use(...handlers)
  let warehouse: Warehouse | undefined
  if (branch) {
    warehouse = await callApi<Warehouse>('POST', '/warehouses', { code: 'ALM-02', name: BRANCH })
    const lines = Object.entries(branch).map(([productId, countedStock]) => ({ productId, expectedStock: '0', countedStock }))
    if (lines.length > 0) await callApi('POST', '/products/stock-adjustments', { reason: 'COUNT', notes: null, warehouseId: warehouse.id, lines })
  }
  const captureRequest = async ({ request }: { request: Request }) => {
    sent.push({ path: new URL(request.url).pathname.replace(/^.*\/companies\/1/, ''), body: await request.clone().json() as Json })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/*'), captureRequest),
    http.put(apiUrl('/companies/1/*'), captureRequest),
    ...handlers,
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, sent, branchId: warehouse?.id as string }
}

const mainRegion = () => within(screen.getByRole('main'))
const dialogRegion = () => within(screen.getByRole('dialog'))
const rowsOf = (table: HTMLElement) => within(table).getAllByRole('row').slice(1).map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))
const tableRows = (name: string) => rowsOf(screen.getByRole('table', { name }))
const retypeText = async (input: HTMLElement, text: string) => {
  await userEvent.clear(input)
  await userEvent.type(input, text)
}
const optionsOf = (select: HTMLElement) => [...(select as HTMLSelectElement).options].map((option) => option.text)

describe('stock by warehouse', () => {
  it('with a single warehouse it does not mention it', async () => {
    await setup('/inventory?q=papel')
    await screen.findByRole('table', { name: 'Existencias' })
    await mainRegion().findByText('Papel bond A4')
    expect(mainRegion().queryByRole('columnheader', { name: 'Almacén' })).toBeNull()
    expect(mainRegion().queryByLabelText('Almacén')).toBeNull()
  })

  it('with several, one row for each, and it filters by warehouse and by name', async () => {
    const { router, branchId } = await setup('/inventory?q=papel', { branch: { [PAPER_ID]: '30' } })
    await mainRegion().findByRole('columnheader', { name: 'Almacén' })
    await waitFor(() => expect(tableRows('Existencias').filter((row) => row[1] === 'Papel bond A4').map((row) => row.slice(2, 6)))
      .toEqual([[MAIN, '120', '0', '120'], [BRANCH, '30', '0', '30']]))
    await userEvent.selectOptions(mainRegion().getByLabelText('Almacén'), BRANCH)
    await waitFor(() => expect(tableRows('Existencias').map((row) => row[2])).toEqual([BRANCH]))
    expect(new URLSearchParams(router.state.location.search).get('warehouse')).toBe(branchId)
  })

  it('edits the limits and the location of one warehouse only', async () => {
    const { sent, branchId } = await setup('/inventory?q=papel', { branch: { [PAPER_ID]: '30' } })
    await waitFor(() => expect(tableRows('Existencias')).toHaveLength(2))
    await userEvent.click(mainRegion().getAllByRole('button', { name: 'Editar límites de Papel bond A4' })[1])
    expect(dialogRegion().getByText(new RegExp(BRANCH)).textContent).toContain('Hay 30')
    await retypeText(dialogRegion().getByLabelText('Stock mínimo'), '40')
    await userEvent.type(dialogRegion().getByLabelText(/^Stock máximo/), '10')
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    expect(sent).toHaveLength(0)
    await retypeText(dialogRegion().getByLabelText(/^Stock máximo/), '90')
    await userEvent.type(dialogRegion().getByLabelText('Ubicación'), 'B-2')
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    await screen.findByText('Cambios guardados')
    expect(sent).toEqual([{
      path: `/inventory/levels/${PAPER_ID}/${branchId}`, body: { minStock: '40', maxStock: '90', location: 'B-2', version: 0 },
    }])
    await waitFor(() => expect(tableRows('Existencias')[1].slice(6, 10)).toEqual(['40', '90', 'B-2', 'Stock bajo']))
    expect(tableRows('Existencias')[0].slice(6, 9)).not.toEqual(['40', '90', 'B-2'])
  })

  it('whoever only reads changes nothing, and without INVENTORY_READ there is no access', async () => {
    const reader = ALL.filter((part) => part !== 'INVENTORY_MANAGE')
    await setup('/inventory?q=papel', { permissions: reader })
    await mainRegion().findByText('Papel bond A4')
    expect(mainRegion().queryByRole('button', { name: /^Editar límites/ })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Almacenes', current: false })?.closest('nav')).toBeFalsy()
    cleanup()
    await setup('/inventory/warehouses', { permissions: reader })
    await mainRegion().findByText(MAIN)
    expect(mainRegion().queryByRole('button', { name: /nuevo almacén|^Editar/i })).toBeNull()
    for (const path of ['/inventory', '/inventory/warehouses']) {
      cleanup()
      await setup(path, { permissions: ['PRODUCTS_READ', 'COMPANY_READ'] })
      expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
    }
  })
})

describe('warehouses', () => {
  it('creates one, and a repeated code is shown in its field', async () => {
    const { sent } = await setup('/inventory/warehouses')
    await mainRegion().findByText(MAIN)
    await userEvent.click(mainRegion().getByRole('button', { name: '+ Nuevo almacén' }))
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    expect(sent).toHaveLength(0)
    await userEvent.type(dialogRegion().getByLabelText(/^Código/), 'ALM-01')
    await userEvent.type(dialogRegion().getByLabelText(/^Nombre/), BRANCH)
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    expect(await dialogRegion().findByText('Ya existe un almacén con ese código en la empresa')).toBeTruthy()
    await retypeText(dialogRegion().getByLabelText(/^Código/), 'ALM-02')
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    expect(await screen.findByText(`Almacén guardado: ${BRANCH}`)).toBeTruthy()
    expect(sent.at(-1)?.body).toEqual({ code: 'ALM-02', name: BRANCH })
    await waitFor(() => expect(tableRows('Almacenes').map((row) => row.slice(0, 4)))
      .toEqual([['ALM-01', MAIN, '—', 'Principal'], ['ALM-02', BRANCH, '—', 'Activo']]))
  })

  it('makes another the main one; the main one cannot be deactivated', async () => {
    await setup('/inventory/warehouses', { branch: {} })
    await userEvent.click(await mainRegion().findByRole('button', { name: `Editar ${BRANCH}` }))
    await userEvent.click(dialogRegion().getByLabelText(/^Es el almacén principal/))
    expect(dialogRegion().getByLabelText<HTMLInputElement>(/^Activo/).disabled).toBe(true)
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    await waitFor(() => expect(tableRows('Almacenes').map((row) => [row[1], row[3]])).toEqual([[BRANCH, 'Principal'], [MAIN, 'Activo']]))
  })

  it('one with stock is not deactivated, and says why; the system name is not sent as its own', async () => {
    const { sent } = await setup('/inventory/warehouses', { branch: { [PAPER_ID]: '30' } })
    await userEvent.click(await mainRegion().findByRole('button', { name: `Editar ${BRANCH}` }))
    await userEvent.click(dialogRegion().getByLabelText(/^Activo/))
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    expect(await dialogRegion().findByText('No se puede desactivar mientras tenga existencias o facturas en proceso')).toBeTruthy()
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Cancelar' }))
    await userEvent.click(mainRegion().getByRole('button', { name: `Editar ${MAIN}` }))
    await userEvent.type(dialogRegion().getByLabelText('Dirección'), 'Calle 1')
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar' }))
    await screen.findByText(`Almacén guardado: ${MAIN}`)
    expect(sent.at(-1)?.body).toEqual({ code: 'ALM-01', address: 'Calle 1', active: true, isDefault: true, version: 0 })
  })
})

describe('one warehouse', () => {
  const linkTargets = () => mainRegion().getAllByRole('link').map((element) => element.getAttribute('href')).filter((to) => to?.includes('?'))

  it('is opened from the list, with only what it has and the three ways of adding to it', async () => {
    const { branchId } = await setup('/inventory/warehouses', { branch: { [PAPER_ID]: '30' } })
    await userEvent.click(await mainRegion().findByRole('link', { name: BRANCH }))
    expect(await mainRegion().findByRole('heading', { level: 1, name: BRANCH })).toBeTruthy()
    await waitFor(() => expect(tableRows('Existencias').map((row) => row.slice(1, 3))).toEqual([['Papel bond A4', '30']]))
    expect(mainRegion().queryByLabelText('Almacén')).toBeNull()
    expect(mainRegion().queryByRole('columnheader', { name: 'Almacén' })).toBeNull()
    expect(linkTargets()).toEqual([
      `/purchases/new?warehouse=${branchId}`, `/inventory/transfers/new?to=${branchId}`, `/products/count?warehouse=${branchId}`,
    ])
  })

  it('an empty one says how goods come in; an inactive one receives nothing; another one does not exist', async () => {
    const { branchId, router } = await setup('/inventory/warehouses', { branch: {} })
    await userEvent.click(await mainRegion().findByRole('link', { name: BRANCH }))
    expect(await mainRegion().findByText(/^Este almacén todavía no tiene mercancía/)).toBeTruthy()
    await callApi('PUT', `/warehouses/${branchId}`, { code: 'ALM-02', name: BRANCH, active: false, isDefault: false, version: 0 })
    cleanup()
    await setup(`/inventory/warehouses/${branchId}`)
    expect(await mainRegion().findByText(/^Este almacén está inactivo/)).toBeTruthy()
    expect(linkTargets()).toEqual([])
    cleanup()
    await setup('/inventory/warehouses/otro')
    expect(await mainRegion().findByText('No encontramos este almacén en la empresa.')).toBeTruthy()
    expect(router).toBeTruthy()
  })

  it('whoever only reads sees the stock without the buttons', async () => {
    const { branchId } = await setup('/inventory', { branch: { [PAPER_ID]: '30' } })
    cleanup()
    await setup(`/inventory/warehouses/${branchId}`, { permissions: ['PRODUCTS_READ', 'INVENTORY_READ', 'COMPANY_READ'] })
    expect(await mainRegion().findByText('Papel bond A4')).toBeTruthy()
    expect(linkTargets()).toEqual([])
  })

  it('the count, the transfer and the purchase open with it', async () => {
    const { branchId } = await setup('/inventory', { branch: { [PAPER_ID]: '30' } })
    const chosenOption = (label: string | RegExp) => (mainRegion().getByLabelText<HTMLSelectElement>(label)).selectedOptions[0].text
    cleanup()
    await setup(`/products/count?warehouse=${branchId}`)
    await mainRegion().findByLabelText('Almacén')
    expect(chosenOption('Almacén')).toBe(BRANCH)
    cleanup()
    await setup(`/inventory/transfers/new?to=${branchId}`)
    await mainRegion().findByLabelText(/^Almacén que recibe/)
    expect([chosenOption(/^Almacén de donde sale/), chosenOption(/^Almacén que recibe/)]).toEqual([MAIN, BRANCH])
    cleanup()
    await setup(`/purchases/new?warehouse=${branchId}`)
    await mainRegion().findByLabelText(/^Almacén que recibe/)
    expect(chosenOption(/^Almacén que recibe/)).toBe(BRANCH)
    expect((mainRegion().getByLabelText<HTMLSelectElement>(/^Recepción/)).value).toBe('COMPLETE')
  })

  it('to the main one, the goods come from another', async () => {
    const { branchId } = await setup('/inventory', { branch: {} })
    const warehouses = await callApi<Warehouse[]>('GET', '/warehouses')
    cleanup()
    await setup(`/inventory/transfers/new?to=${warehouses.find((warehouse) => warehouse.isDefault)?.id}`)
    expect((await mainRegion().findByLabelText<HTMLSelectElement>(/^Almacén de donde sale/)).value).toBe(branchId)
  })
})

describe('products', () => {
  it('the opening stock enters the chosen warehouse; with a single one it is not asked', async () => {
    const { sent, branchId } = await setup('/products/new', { branch: {}, permissions: [...ALL, 'PRODUCTS_CREATE'] })
    await userEvent.selectOptions(await mainRegion().findByLabelText('Almacén de la existencia inicial'), BRANCH)
    await userEvent.type(mainRegion().getByLabelText(/^Nombre/), 'Grapadora')
    await userEvent.selectOptions(mainRegion().getByLabelText(/^Categoría/), mockCategoryId(1, 'OTHER'))
    await userEvent.type(mainRegion().getByLabelText(/^Precio de venta/), '100')
    await retypeText(mainRegion().getByLabelText('Existencia inicial'), '7')
    await userEvent.click(mainRegion().getByRole('button', { name: 'Guardar artículo' }))
    await screen.findByText('Artículo registrado correctamente')
    expect(sent[0].body).toMatchObject({ initialStock: '7', warehouseId: branchId })
    cleanup()
    resetProductsMock()
    await setup('/products/new', { permissions: [...ALL, 'PRODUCTS_CREATE'] })
    await mainRegion().findByLabelText('Existencia inicial')
    expect(mainRegion().queryByLabelText('Almacén de la existencia inicial')).toBeNull()
  })

  it('the record shows each warehouse, and the adjustment is made in the chosen one', async () => {
    const { sent, branchId } = await setup(`/products/${PAPER_ID}?tab=inventory`, { branch: { [PAPER_ID]: '30' } })
    await screen.findByRole('table', { name: 'Existencias por almacén' })
    await waitFor(() => expect(tableRows('Existencias por almacén').map((row) => row.slice(0, 2))).toEqual([[MAIN, '120'], [BRANCH, '30']]))
    await userEvent.click(mainRegion().getByRole('button', { name: 'Ajustar existencias' }))
    await userEvent.selectOptions(await dialogRegion().findByLabelText('Almacén'), BRANCH)
    await dialogRegion().findByText('30', { selector: 'strong' })
    await userEvent.selectOptions(dialogRegion().getByLabelText(/^Motivo/), 'COUNT')
    await userEvent.type(dialogRegion().getByLabelText(/^Existencias reales/), '28')
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Guardar ajuste' }))
    await screen.findByText(/^Ajuste AJU-\d+ registrado/)
    expect(sent[0].body).toMatchObject({ warehouseId: branchId, lines: [{ productId: PAPER_ID, expectedStock: '30', countedStock: '28' }] })
    await waitFor(() => expect(tableRows('Existencias por almacén').map((row) => row[1])).toEqual(['120', '28']))
    await userEvent.click(mainRegion().getByRole('button', { name: 'Movimientos' }))
    const history = await screen.findByRole('table', { name: 'Historial de existencias' })
    await waitFor(() => expect(within(history).getAllByRole('cell', { name: BRANCH })).toHaveLength(2))
  })

  it('counts one warehouse at a time, also what has never been in it', async () => {
    const { sent, branchId } = await setup('/products/count?q=papel', { branch: { [PAPER_ID]: '30' } })
    await userEvent.selectOptions(await mainRegion().findByLabelText('Almacén'), BRANCH)
    await waitFor(() => expect(mainRegion().getByLabelText('Contado de Papel bond A4').closest('tr')?.textContent).toContain('30'))
    await userEvent.type(mainRegion().getByLabelText('Contado de Papel bond A4'), '29')
    await retypeText(mainRegion().getByLabelText('Buscar producto'), 'archivador')
    await userEvent.type(await mainRegion().findByLabelText('Contado de Archivador esencial'), '4')
    // What was typed belongs to this warehouse.
    expect(mainRegion().getByLabelText<HTMLSelectElement>('Almacén').disabled).toBe(true)
    await userEvent.click(mainRegion().getByRole('button', { name: 'Registrar conteo' }))
    await screen.findByText(/^Conteo AJU-\d+ registrado/)
    expect(sent[0].body).toMatchObject({
      warehouseId: branchId,
      lines: [{ productId: PAPER_ID, expectedStock: '30', countedStock: '29' }, { productId: BINDER_ID, expectedStock: '0', countedStock: '4' }],
    })
  })
})

describe('documents', () => {
  it('the point of sale sells from the chosen warehouse, only what it has, and remembers it', async () => {
    const { sent, branchId } = await setup('/pos', { branch: { [BINDER_ID]: '2' } })
    await userEvent.selectOptions(await mainRegion().findByLabelText('Vender desde'), BRANCH)
    await userEvent.type(await mainRegion().findByLabelText(/^Código de barras/), `${BINDER_CODE}{Enter}`)
    const quantity = await mainRegion().findByLabelText('Cantidad de Archivador esencial')
    await retypeText(quantity, '3')
    expect(await mainRegion().findByText('Existencias insuficientes: disponibles 2')).toBeTruthy()
    // The other one does have enough.
    await userEvent.selectOptions(mainRegion().getByLabelText('Vender desde'), MAIN)
    await waitFor(() => expect(mainRegion().queryByText(/^Existencias insuficientes/)).toBeNull())
    await userEvent.selectOptions(mainRegion().getByLabelText('Vender desde'), BRANCH)
    await retypeText(quantity, '2')
    const customer = mainRegion().getByLabelText<HTMLSelectElement>(/^Cliente/)
    await waitFor(() => expect(customer.options.length).toBeGreaterThan(1))
    await userEvent.selectOptions(customer, customer.options[1].value)
    await waitFor(() => expect(mainRegion().getByLabelText<HTMLSelectElement>(/^Cuenta/).options.length).toBeGreaterThan(1))
    await userEvent.selectOptions(mainRegion().getByLabelText(/^Cuenta/), accountIdOf(1, 'GENERAL_CASH'))
    await waitFor(() => expect(mainRegion().getByRole<HTMLButtonElement>('button', { name: /^Cobrar/ }).disabled).toBe(false))
    await userEvent.click(mainRegion().getByRole('button', { name: /^Cobrar/ }))
    await waitFor(() => expect(sent.find((request) => request.path === '/invoices')?.body).toMatchObject({ warehouseId: branchId, lines: [{ quantity: '2' }] }))
    await userEvent.click(await screen.findByRole('button', { name: 'Nueva venta' }))
    expect((await mainRegion().findByLabelText<HTMLSelectElement>('Vender desde')).value).toBe(branchId)
  })

  it('a draft invoice keeps its warehouse', async () => {
    const { sent, branchId, router } = await setup('/invoices/new', { branch: { [INK_ID]: '30' } })
    await userEvent.selectOptions(await mainRegion().findByLabelText('Almacén de donde sale'), BRANCH)
    const customer = mainRegion().getByLabelText(/^Cliente/)
    await waitFor(() => expect(optionsOf(customer)).toContain('Ángel Manuel Francis Santana'))
    await userEvent.selectOptions(customer, 'Ángel Manuel Francis Santana')
    const product = mainRegion().getByLabelText(/^Producto o servicio/)
    await waitFor(() => expect(optionsOf(product)).toContain('Cartucho de tinta'))
    await userEvent.selectOptions(product, 'Cartucho de tinta')
    await waitFor(() => expect(mainRegion().getByLabelText<HTMLSelectElement>(/^ITBIS\*?$/).value).not.toBe(''))
    await retypeText(mainRegion().getByLabelText(/^Cantidad/), '31')
    await userEvent.click(mainRegion().getByRole('button', { name: 'Guardar borrador' }))
    await waitFor(() => expect(sent.find((request) => request.path === '/invoices')?.body.warehouseId).toBe(branchId))
    expect(await mainRegion().findByText(`Almacén de donde sale: ${BRANCH}`)).toBeTruthy()
    await router.navigate(`${router.state.location.pathname}/edit`)
    expect((await mainRegion().findByLabelText<HTMLSelectElement>('Almacén de donde sale')).value).toBe(branchId)
    expect(await mainRegion().findByText(/disponibles 30/)).toBeTruthy()
  })

  it('a purchase is received where it says, with a single warehouse nothing is asked or sent', async () => {
    const PENDING = '/purchases/00000000-0000-4000-b000-000100000001?tab=receptions'
    const registerMovement = async () => {
      await screen.findByRole('table', { name: 'Productos de la compra' })
      await userEvent.click(mainRegion().getByRole('button', { name: 'Registrar recepción' }))
    }
    const several = await setup(PENDING, { branch: {} })
    await registerMovement()
    await userEvent.selectOptions(await dialogRegion().findByLabelText('Almacén que recibe'), BRANCH)
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Registrar recepción' }))
    await screen.findByText(/^Recepción RCP-000001 registrada/)
    expect(several.sent[0].body.warehouseId).toBe(several.branchId)
    cleanup()
    resetPurchasesMock()
    resetProductsMock()
    const single = await setup(PENDING)
    await registerMovement()
    expect(dialogRegion().queryByLabelText('Almacén que recibe')).toBeNull()
    await userEvent.click(dialogRegion().getByRole('button', { name: 'Registrar recepción' }))
    await screen.findByText(/^Recepción RCP-000001 registrada/)
    expect(single.sent[0].body).not.toHaveProperty('warehouseId')
  })

  it('a new purchase says which warehouse receives it', async () => {
    await setup('/purchases/new', { branch: {} })
    expect(optionsOf(await mainRegion().findByLabelText('Almacén que recibe'))).toEqual([MAIN, BRANCH])
    cleanup()
    resetProductsMock()
    await setup('/purchases/new')
    await mainRegion().findByLabelText(/^Recepción/)
    expect(mainRegion().queryByLabelText('Almacén que recibe')).toBeNull()
  })
})
