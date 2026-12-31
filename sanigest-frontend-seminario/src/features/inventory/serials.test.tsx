// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/shared/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createPurchasesHandlers, resetPurchasesMock } from '@/mocks/purchases'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { countSerials, scannedBefore } from './model/adjustments'
import type { InvoiceDetail } from '@/features/invoices/model/types'
import type { PurchaseDetail } from '@/features/purchases/model/types'
import type { ProductDetail } from '@/features/products/model/types'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import type { StockSerial } from './api/inventoryApi'
import type { Warehouse } from '@/features/warehouses/api/warehousesApi'
import type { StockTransfer } from './api/transfersApi'
import { isSerial, parseSerials, quantityWith, serialsProblem } from './model/serials'

/** Serial numbers on the real routes: from the purchase of a laptop to the warranty of whoever bought it. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  for (const flag of ['PRODUCTS', 'INVOICES', 'PURCHASES', 'SUPPLIERS', 'CUSTOMERS']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  for (const reset of [resetInvoicesMock, resetCustomersMock, resetPurchasesMock, resetSuppliersMock, resetProductsMock, resetMovementsMock]) reset()
  localStorage.clear()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = [
  'PRODUCTS_READ', 'PRODUCTS_CREATE', 'PRODUCTS_UPDATE', 'INVENTORY_READ', 'INVENTORY_MANAGE', 'COMPANY_READ', 'CUSTOMERS_READ', 'SUPPLIERS_READ',
  'INVOICES_READ', 'INVOICES_CREATE', 'INVOICES_CANCEL', 'PURCHASES_READ', 'PURCHASES_CREATE', 'PURCHASES_UPDATE',
]
const TODAY = todayIso()
const LAPTOP = 'Laptop Pro 14'

type Json = Record<string, unknown>

async function callApi<T>(method: string, path: string, body?: Json): Promise<T> {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
    ...(body && { body: JSON.stringify(body) }),
  })
  if (!response.ok) throw new Error(await response.text())
  return (await response.json() as { data: T }).data
}

/** The backend, with a laptop that has these units. */
async function backend(serials: string[] = [], permissions = ALL) {
  const handlers = [
    ...createInvoicesHandlers({ latencyMs: 0 }), ...createPurchasesHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }), ...createProductsHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
  ]
  server.use(...handlers)
  const laptop = await callApi<ProductDetail>('POST', '/products', {
    type: 'PRODUCT', name: LAPTOP, category: 'TECHNOLOGY', unit: 'UNIT', cost: '40000.00', price: '60000.00', taxRate: '18.00',
    trackInventory: true, tracking: 'SERIAL', warrantyMonths: 12, minStock: '1', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
  })
  if (serials.length > 0) {
    await callApi('POST', '/products/stock-adjustments', {
      reason: 'COUNT', notes: null, lines: serials.map((lot) => ({ productId: laptop.id, lot, expectedStock: '0', countedStock: '1' })),
    })
  }
  const sent: { path: string; body: Json }[] = []
  const capture = async ({ request }: { request: Request }) => {
    sent.push({ path: new URL(request.url).pathname.replace(/^.*\/companies\/1/, ''), body: await request.clone().json() as Json })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/companies/1/settings'), () => fail(403)),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/*'), capture),
    http.put(apiUrl('/companies/1/*'), capture),
    ...handlers,
  )
  return { laptop, sent }
}

function open(entry: string) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const main = () => within(screen.getByRole('main'))
const dialog = () => within(screen.getByRole('dialog'))
const rows = (name: string) => within(screen.getByRole('table', { name })).getAllByRole('row').slice(1)
  .map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))
const click = async (scope: ReturnType<typeof main>, name: string) => userEvent.click(await scope.findByRole('button', { name }))
const chosen = (label: string) => within(screen.getByRole('list', { name: `${label}: elegidos` })).getAllByRole('listitem').map((li) => li.textContent?.slice(0, -1))
const serialsOf = async (query = '') => (await callApi<{ items: StockSerial[] }>('GET', `/inventory/serials?${query}`)).items
async function paste(input: HTMLElement, text: string) {
  await userEvent.click(input)
  await userEvent.paste(text)
}

async function pendingPurchase(productId: string, quantity: string) {
  const { items: [supplier] } = await callApi<{ items: { id: string }[] }>('GET', '/suppliers?status=ACTIVE')
  return callApi<PurchaseDetail>('POST', '/purchases', {
    type: 'PURCHASE', status: 'REGISTERED', supplierId: supplier.id, receiptType: 'CREDITO_FISCAL', ncf: 'B0100000077', documentDate: TODAY, paymentCondition: 'CREDIT',
    dueDate: addDays(TODAY, 30), receptionStatus: 'PENDING', costType: 'COST_OF_SALES',
    lines: [{ productId, quantity, unitCost: '40000.00', itbisRate: '0.00' }],
  })
}
async function customerId() {
  return (await callApi<{ items: { id: string }[] }>('GET', '/customers?status=ACTIVE')).items[0].id
}
const sell = async (productId: string, serials: string[]) => callApi<InvoiceDetail>('POST', '/invoices', {
  customerId: await customerId(), receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CREDIT', issueDate: TODAY, dueDate: addDays(TODAY, 30), status: 'ISSUED',
  lines: [{ productId, quantity: String(serials.length), unitPrice: '60000.00', itbisRate: '18.00', serials }],
})

describe('rules', () => {
  it('reads what a scanner sends and a pasted list', () => {
    expect(parseSerials(' ab-1 \r\nAB-2,ab-3;AB-4\tab 5\n\n')).toEqual(['AB-1', 'AB-2', 'AB-3', 'AB-4', 'AB 5'])
    expect(['AB-1', 'A', 'X'.repeat(60)].every(isSerial)).toBe(true)
    expect(['', 'A(1)', 'A|1', 'A=1', 'Ñ1', 'X'.repeat(61)].some(isSerial)).toBe(false)
  })

  it('there must be as many as units, and the quantity only follows them while they match', () => {
    expect([serialsProblem(['A'], '1'), serialsProblem([], '2')]).toEqual([null, 'Debe haber tantos números de serie como unidades: 2'])
    expect([quantityWith('1', [], ['A']), quantityWith('1', ['A'], ['A', 'B']), quantityWith('2', ['A', 'B'], ['A']), quantityWith('1', ['A'], [])]).toEqual(['1', '2', '1', '1'])
    // The five agreed in a quote are not lowered by scanning the first one.
    expect(quantityWith('5', [], ['A'])).toBe('5')
  })

  it('a count only records the differences, and it can be reopened', () => {
    const product = { productId: 'p', sku: 'S', productName: 'P' }
    const lines = (present: string[]) => countSerials(product, ['A', 'B'], present).map((e) => [e.lot, e.expected, e.text])
    expect(lines(['B', 'C'])).toEqual([['A', '1', '0'], ['C', '0', '1']])
    expect(lines(['A', 'B'])).toEqual([['A', '1', '1']])
    expect(scannedBefore(['A', 'B'], countSerials(product, ['A', 'B'], ['B', 'C']))).toEqual(['B', 'C'])
    expect(scannedBefore(['A', 'B'], [])).toEqual([])
  })
})

describe('product', () => {
  it('is created with its warranty and without opening stock', async () => {
    const { sent } = await backend()
    open('/products/new')
    await userEvent.type(await screen.findByLabelText(/^Nombre/), 'Monitor')
    await userEvent.selectOptions(screen.getByLabelText(/^Categoría/), 'TECHNOLOGY')
    await userEvent.type(screen.getByLabelText(/^Precio de venta/), '9000')
    expect(screen.queryByLabelText(/^Garantía/)).toBeNull()
    await userEvent.selectOptions(screen.getByLabelText('Seguimiento'), 'Por número de serie')
    expect((screen.getByLabelText('Existencia inicial') as HTMLInputElement).readOnly).toBe(true)
    await userEvent.type(screen.getByLabelText(/^Garantía/), '121')
    await click(main(), 'Guardar artículo')
    expect(await screen.findByText('Escribe un número entero de meses, de 1 a 120')).toBeTruthy()
    await userEvent.clear(screen.getByLabelText(/^Garantía/))
    await userEvent.type(screen.getByLabelText(/^Garantía/), '24')
    await click(main(), 'Guardar artículo')
    await screen.findByText('Artículo registrado correctamente')
    expect(sent[0].body).toMatchObject({ tracking: 'SERIAL', warrantyMonths: 24 })
    expect(sent[0].body).not.toHaveProperty('initialStock')
  })

  it('editing it keeps its warranty', async () => {
    const { laptop, sent } = await backend(['SN-1'])
    open(`/products/${laptop.id}/edit`)
    const name = await screen.findByLabelText(/^Nombre/)
    expect((screen.getByLabelText<HTMLSelectElement>('Seguimiento')).disabled).toBe(true)
    await userEvent.type(name, ' M5')
    await click(main(), 'Guardar cambios')
    await waitFor(() => expect(sent).toHaveLength(1))
    expect(sent[0].body).toMatchObject({ tracking: 'SERIAL', warrantyMonths: 12 })
  })
})

describe('from the purchase to the warranty', () => {
  it('receives with a scanner and a pasted list, sells one, and the search leads to all of it', async () => {
    const { laptop, sent } = await backend()
    const purchase = await pendingPurchase(laptop.id, '3')
    sent.length = 0
    open(`/purchases/${purchase.id}?tab=receptions`)
    await click(main(), 'Registrar recepción')
    const label = `Números de serie de ${LAPTOP}`
    const field = await dialog().findByLabelText(label)
    await click(dialog(), 'Registrar recepción')
    expect(await dialog().findByText('Indica la cantidad recibida de al menos un producto')).toBeTruthy()
    await userEvent.type(field, 'sn-1{Enter}')
    await paste(field, 'SN-2\nSN-3\nSN-4\nSN-1')
    expect(chosen(label)).toEqual(['SN-1', 'SN-2', 'SN-3', 'SN-4'])
    expect(dialog().getByText('SN-1 está repetido')).toBeTruthy()
    await click(dialog(), 'Registrar recepción')
    expect(await dialog().findByText(/Supera lo pendiente: 3$/)).toBeTruthy()
    await click(dialog(), 'Quitar SN-4')
    await click(dialog(), 'Registrar recepción')
    await screen.findByText(/^Recepción RCP-000001 registrada\./)
    expect(sent.map((s) => s.body.lines)).toEqual([[{ productId: laptop.id, quantity: '3', serials: ['SN-1', 'SN-2', 'SN-3'] }]])
    await waitFor(() => expect(rows('Entregas recibidas')[0][2]).toBe(`3 × ${LAPTOP} (SN-1, SN-2, SN-3)`))
    cleanup()

    const invoice = await sell(laptop.id, ['SN-2'])
    const router = open('/inventory')
    await userEvent.click(await screen.findByRole('link', { name: 'Números de serie' }))
    await userEvent.type(await screen.findByLabelText('Buscar número de serie'), 'sn-2')
    await waitFor(() => expect(rows('Números de serie')).toHaveLength(1))
    const table = within(screen.getByRole('table', { name: 'Números de serie' }))
    expect(table.getByRole('link', { name: purchase.number }).getAttribute('href')).toBe(`/purchases/${purchase.id}`)
    expect(table.getByRole('link', { name: invoice.number }).getAttribute('href')).toBe(`/invoices/${invoice.id}`)
    expect((await table.findByRole('link', { name: invoice.customerName })).getAttribute('href')).toBe(`/customers/${invoice.customerId}`)
    expect(rows('Números de serie')[0][2]).toBe('Vendido')
    expect(rows('Números de serie')[0].at(-1)).toMatch(/^Hasta el .+ Vigente$/)
    expect(router.state.location.search).toBe('?q=sn-2')
  })

  it('without INVENTORY_READ there is no access', async () => {
    await backend(['SN-1'], ['PRODUCTS_READ', 'COMPANY_READ'])
    open('/inventory/serials')
    await waitFor(() => expect(screen.queryByRole('table')).toBeNull())
    expect(screen.queryByLabelText('Buscar número de serie')).toBeNull()
  })

  it('the product shows the ones in stock and its history says which ones moved', async () => {
    const { laptop } = await backend(['SN-1', 'SN-2'])
    await sell(laptop.id, ['SN-1'])
    open(`/products/${laptop.id}?tab=inventory`)
    await waitFor(() => expect(rows('Números de serie').map((r) => r[0])).toEqual(['SN-2']))
    expect(screen.getByText('12 meses')).toBeTruthy()
    cleanup()
    open(`/products/${laptop.id}?tab=history`)
    await waitFor(() => expect(rows('Historial de existencias').map((r) => r[1])).toContain('Ajuste: Conteo físicoNúmeros de serie: SN-2'))
  })
})

describe('invoice', () => {
  const pick = async (id: string) => {
    const item = await screen.findByLabelText<HTMLSelectElement>(/^Producto o servicio/)
    await waitFor(() => expect([...item.options].some((o) => o.value === id)).toBe(true))
    await userEvent.selectOptions(item, id)
    const customer = screen.getByLabelText<HTMLSelectElement>(/^Cliente/)
    await waitFor(() => expect(customer.options.length).toBeGreaterThan(1))
    await userEvent.selectOptions(customer, customer.options[1].value)
    await userEvent.selectOptions(screen.getByLabelText(/^Condición de pago/), 'Crédito')
    return screen.findByLabelText('Números de serie')
  }

  it('choosing them sets the quantity; issuing requires them and a draft does not', async () => {
    const { laptop, sent } = await backend(['SN-1', 'SN-2', 'SN-3'])
    open('/invoices/new')
    const field = await pick(laptop.id)
    await click(main(), 'Emitir factura')
    expect(await screen.findByText('Debe haber tantos números de serie como unidades: 1')).toBeTruthy()
    expect(screen.queryByRole('dialog')).toBeNull()
    await click(main(), 'SN-2')
    await userEvent.type(field, 'sn-9{Enter}')
    expect(screen.getByText('SN-9 no está entre los que se pueden elegir')).toBeTruthy()
    await userEvent.type(field, 'sn-3{Enter}')
    expect(chosen('Números de serie')).toEqual(['SN-2', 'SN-3'])
    expect((screen.getByLabelText(/^Cantidad/) as HTMLInputElement).value).toBe('2')
    await click(main(), 'Emitir factura')
    await click(within(await screen.findByRole('dialog')), 'Emitir factura')
    expect(await screen.findByText('Números de serie: SN-2, SN-3')).toBeTruthy()
    expect((sent[0].body.lines as Json[])[0]).toMatchObject({ quantity: '2', serials: ['SN-2', 'SN-3'] })
    // The same one cannot be sold twice.
    await expect(sell(laptop.id, ['SN-2'])).rejects.toThrow('SN-2 no está disponible en este almacén')
  })

  it('a draft without them can be saved, and what is typed without Enter is not lost', async () => {
    const { laptop, sent } = await backend(['SN-1'])
    open('/invoices/new')
    await userEvent.type(await pick(laptop.id), 'sn-1')
    await click(main(), 'Guardar borrador')
    await waitFor(() => expect(sent).toHaveLength(1))
    expect((sent[0].body.lines as Json[])[0]).toMatchObject({ quantity: '1', serials: ['SN-1'] })
  })

  it('a credit note makes the ones that come back available again', async () => {
    const { laptop, sent } = await backend(['SN-1', 'SN-2'])
    const invoice = await sell(laptop.id, ['SN-1', 'SN-2'])
    sent.length = 0
    open(`/invoices/${invoice.id}`)
    await click(main(), 'Nota de crédito')
    const label = `Números de serie que vuelven de ${LAPTOP}`
    await dialog().findByLabelText(label)
    await click(dialog(), 'SN-2')
    await userEvent.type(dialog().getByLabelText(/^Motivo/), 'Pantalla dañada')
    await click(dialog(), 'Emitir nota de crédito')
    await waitFor(() => expect(sent[0]?.body.lines).toEqual([{ line: 0, quantity: '1', serials: ['SN-2'] }]))
    await waitFor(async () => expect((await serialsOf('status=IN_STOCK')).map((s) => [s.serial, s.saleId])).toEqual([['SN-2', null]]))
  })
})

describe('point of sale', () => {
  it('scanning the serial number adds that unit once', async () => {
    const { laptop } = await backend(['SN-1', 'SN-2'])
    open('/pos')
    const scan = await screen.findByLabelText('Código de barras, SKU o nombre')
    await userEvent.type(scan, 'sn-1{Enter}')
    const label = `Números de serie de ${LAPTOP}`
    await screen.findByLabelText(label)
    expect(chosen(label)).toEqual(['SN-1'])
    await userEvent.type(scan, 'SN-1{Enter}')
    await userEvent.type(scan, 'SN-2{Enter}')
    await waitFor(() => expect(chosen(label)).toEqual(['SN-1', 'SN-2']))
    expect((screen.getByLabelText(`Cantidad de ${LAPTOP}`) as HTMLInputElement).value).toBe('2')
    // By its SKU, the unit is missing.
    await userEvent.type(scan, `${laptop.sku}{Enter}`)
    expect(await screen.findByText('Existencias insuficientes: disponibles 2')).toBeTruthy()
    await click(main(), 'Quitar SN-2')
    await userEvent.clear(screen.getByLabelText(`Cantidad de ${LAPTOP}`))
    await userEvent.type(screen.getByLabelText(`Cantidad de ${LAPTOP}`), '2')
    expect(await screen.findByText('Debe haber tantos números de serie como unidades: 2')).toBeTruthy()
  })
})

describe('return to the supplier', () => {
  it('only the ones that purchase brought', async () => {
    const { laptop, sent } = await backend(['OTHER-1'])
    const purchase = await pendingPurchase(laptop.id, '2')
    await callApi('POST', `/purchases/${purchase.id}/receptions`, {
      receptionDate: TODAY, notes: null, purchaseVersion: purchase.version, lines: [{ productId: laptop.id, quantity: '2', serials: ['SN-1', 'SN-2'] }],
    })
    sent.length = 0
    open(`/purchases/${purchase.id}?tab=notes`)
    await click(main(), 'Registrar nota del proveedor')
    const field = await dialog().findByLabelText(`Números de serie de ${LAPTOP}`)
    await userEvent.type(field, 'OTHER-1{Enter}')
    expect(dialog().getByText('OTHER-1 no está entre los que se pueden elegir')).toBeTruthy()
    await userEvent.type(field, 'SN-1{Enter}')
    await userEvent.type(dialog().getByLabelText(/^NCF/), 'B0400000009')
    await userEvent.type(dialog().getByLabelText(/^Motivo/), 'No enciende')
    await userEvent.type(dialog().getByLabelText(/^Bienes/), '40000')
    await click(dialog(), 'Registrar nota')
    await waitFor(() => expect(sent[0]?.body.returned).toEqual([{ productId: laptop.id, quantity: '1', serials: ['SN-1'] }]))
    await waitFor(async () => expect((await serialsOf('query=SN-1'))[0].status).toBe('RETURNED_TO_SUPPLIER'))
  })
})

describe('transfer', () => {
  it('sends the ones chosen, and says which ones arrived', async () => {
    const { laptop, sent } = await backend(['SN-1', 'SN-2', 'SN-3'])
    const branch = await callApi<Warehouse>('POST', '/warehouses', { code: 'ALM-02', name: 'Sucursal Naco' })
    sent.length = 0
    open('/inventory/transfers/new?q=laptop%20pro')
    await userEvent.type(await screen.findByLabelText(`Cantidad a enviar de ${LAPTOP}`), '2')
    await userEvent.selectOptions(screen.getByLabelText(/^Almacén que recibe/), branch.id)
    const label = `Números de serie de ${LAPTOP}`
    await screen.findByLabelText(label)
    await click(main(), 'SN-1')
    await click(main(), 'Guardar borrador')
    expect(await screen.findByText('Números de serie: SN-1')).toBeTruthy()
    expect((sent[0].body as unknown as StockTransfer).lines).toEqual([{ productId: laptop.id, quantity: '2', serials: ['SN-1'] }])

    // One is missing: it cannot be sent yet.
    await click(main(), 'Enviar')
    await click(dialog(), 'Enviar')
    expect(await screen.findByText('Debe haber tantos números de serie como unidades: 2')).toBeTruthy()
    await userEvent.click(screen.getByRole('link', { name: 'Editar' }))
    await click(main(), 'SN-2')
    await click(main(), 'Guardar borrador')
    await click(main(), 'Enviar')
    await click(dialog(), 'Enviar')
    await click(main(), 'Recibir')
    const arrived = `Números de serie de ${LAPTOP} que llegaron`
    expect(chosen(arrived)).toEqual(['SN-1', 'SN-2'])
    await click(dialog(), 'Quitar SN-1')
    await click(dialog(), 'Registrar recepción')
    await waitFor(() => expect(sent.at(-1)?.body.lines).toEqual([{ productId: laptop.id, quantity: '1', serials: ['SN-2'] }]))
    await waitFor(async () => expect((await serialsOf()).map((s) => [s.serial, s.warehouseId === branch.id, s.warehouseId === null]))
      .toEqual([['SN-1', false, true], ['SN-2', true, false], ['SN-3', false, false]]))
  })
})

describe('adjustments and counts', () => {
  it('writes off the ones that are gone and adds the ones that turned up', async () => {
    const { laptop, sent } = await backend(['SN-1', 'SN-2'])
    open(`/products/${laptop.id}?tab=inventory`)
    await click(main(), 'Ajustar existencias')
    await dialog().findByRole('button', { name: 'SN-1' })
    await click(dialog(), 'Guardar ajuste')
    expect(await dialog().findByText('Indica al menos un número de serie')).toBeTruthy()
    await userEvent.selectOptions(dialog().getByLabelText(/^Motivo/), 'DAMAGE')
    expect(dialog().queryByLabelText('Aparecieron')).toBeNull()
    await userEvent.selectOptions(dialog().getByLabelText(/^Motivo/), 'COUNT')
    await click(dialog(), 'SN-1')
    await userEvent.type(dialog().getByLabelText('Aparecieron'), 'sn-7{Enter}')
    await click(dialog(), 'Guardar ajuste')
    await screen.findByText('Ajuste AJU-000002 registrado')
    expect(sent[0].body.lines).toEqual([
      { productId: laptop.id, lot: 'SN-1', expectedStock: '1', countedStock: '0' }, { productId: laptop.id, lot: 'SN-7', expectedStock: '0', countedStock: '1' },
    ])
  })

  it('the count says which ones are missing and which ones are new', async () => {
    const { laptop, sent } = await backend(['SN-1', 'SN-2'])
    open('/products/count?q=laptop%20pro')
    await click(main(), `Contar números de serie de ${LAPTOP}`)
    await paste(await dialog().findByLabelText('Los que hay'), 'SN-2\nSN-8')
    expect(dialog().getByText('Faltan: SN-1')).toBeTruthy()
    expect(dialog().getByText('Nuevos: SN-8')).toBeTruthy()
    await click(dialog(), 'Añadir al conteo')
    expect(main().getByText('2 diferencias')).toBeTruthy()
    await click(main(), 'Registrar conteo')
    await screen.findByText(/^Conteo AJU-000002 registrado\./)
    expect((sent[0].body.lines as Json[]).map((l) => [l.productId === laptop.id, l.lot, l.countedStock])).toEqual([[true, 'SN-1', '0'], [true, 'SN-8', '1']])
  })
})
