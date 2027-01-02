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
import { createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { mockCategoryId } from '@/mocks/productCategories'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createPurchasesHandlers, resetPurchasesMock } from '@/mocks/purchases'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import type { PurchaseDetail } from '@/types/purchases'
import type { ProductDetail } from '@/types/products'
import type { Warehouse } from '@/types/warehouses'
import type { StockTransfer } from '@/types/inventory'
import { expiresUntil, expiryStatus, lotWithDate } from '@/services/inventory/lots'

/** Stock by lot on the real routes: each screen that receives, counts, sells or moves a product controlled by lot. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  for (const flag of ['PRODUCTS', 'INVOICES', 'PURCHASES', 'SUPPLIERS']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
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
  'INVOICES_READ', 'INVOICES_CREATE', 'PURCHASES_READ', 'PURCHASES_CREATE', 'PURCHASES_UPDATE',
]
const TODAY = todayIso()
const PAST = addDays(TODAY, -3)
const SOON = addDays(TODAY, 10)
const LATER = addDays(TODAY, 200)
const MILK = 'Leche entera'

type Json = Record<string, unknown>

async function callApi<T>(method: string, path: string, body?: Json): Promise<T> {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
    ...(body && { body: JSON.stringify(body) }),
  })
  if (!response.ok) throw new Error(await response.text())
  return (await response.json() as { data: T }).data
}

const createLine = (productId: string, lot: string, countedStock: string, expiresOn?: string) => ({ productId, lot, expectedStock: '0', countedStock, ...(expiresOn && { expiresOn }) })

/** The backend, with a milk that has 5 expired, 10 that expire soon and 20 that expire later, unless `empty`. */
async function createBackend({ permissions = ALL, empty = false }: { permissions?: string[]; empty?: boolean } = {}) {
  const handlers = [
    ...createInvoicesHandlers({ latencyMs: 0 }), ...createPurchasesHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }), ...createProductsHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
  ]
  server.use(...handlers)
  const milk = await callApi<ProductDetail>('POST', '/products', {
    type: 'PRODUCT', name: MILK, categoryId: mockCategoryId(1, 'FOOD_AND_BEVERAGES'), unit: 'UNIT', cost: '50.00', price: '80.00', taxRate: '0.00', taxExempt: true,
    trackInventory: true, tracking: 'LOT', minStock: '5', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
  })
  if (!empty) {
    await callApi('POST', '/products/stock-adjustments', {
      reason: 'COUNT', notes: null, lines: [createLine(milk.id, 'L-2', '10', SOON), createLine(milk.id, 'L-1', '5', PAST), createLine(milk.id, 'L-3', '20', LATER)],
    })
  }
  const sent: { path: string; body: Json }[] = []
  const captureRequest = async ({ request }: { request: Request }) => {
    const path = new URL(request.url).pathname.replace(/^.*\/companies\/1/, '')
    // It asks for the customer's prices with a POST, which saves nothing.
    if (path !== '/invoices/prices') sent.push({ path, body: await request.clone().json() as Json })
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
  return { milk, sent }
}

function openScreen(entry: string) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const mainRegion = () => within(screen.getByRole('main'))
const dialogRegion = () => within(screen.getByRole('dialog'))
const tableRows = (name: string) => within(screen.getByRole('table', { name })).getAllByRole('row').slice(1)
  .map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))
const retypeText = async (input: HTMLElement, text: string) => {
  await userEvent.clear(input)
  if (text) await userEvent.type(input, text)
}
const optionsOf = (select: HTMLElement) => [...(select as HTMLSelectElement).options].map((option) => option.text)
const clickButton = async (scope: ReturnType<typeof mainRegion>, name: string) => userEvent.click(await scope.findByRole('button', { name }))

describe('expiry', () => {
  it('on its last day it can still be sold, and it is marked from 30 days before', () => {
    const expiryLabel = (date: string | null) => expiryStatus(date, 30, '2026-12-31').label
    expect([null, '2026-12-30', '2026-12-31', '2027-01-01', '2027-01-30', '2027-01-31'].map(expiryLabel))
      .toEqual(['No vence', 'Vencido', 'Vence hoy', 'Vence en 1 día', 'Vence en 30 días', 'Vigente'])
    expect([expiresUntil('expired', '2026-12-31'), expiresUntil('15', '2026-12-31')]).toEqual(['2026-12-30', '2027-01-15'])
    expect([lotWithDate({ lot: null, expiresOn: null }), lotWithDate({ lot: 'A', expiresOn: null })]).toEqual(['Sin lote', 'A'])
  })
})

describe('list of lots', () => {
  it('what expires first at the top, and it filters by expiry', async () => {
    await createBackend()
    const router = openScreen('/inventory')
    await userEvent.click(await screen.findByRole('link', { name: 'Lotes' }))
    await waitFor(() => expect(tableRows('Lotes').map((row) => [row[0], row[1], row[3], row[6]])).toEqual([
      ['L-1', MILK, '5', 'Vencido'], ['L-2', MILK, '10', 'Vence en 10 días'], ['L-3', MILK, '20', 'Vigente'],
    ]))
    await userEvent.selectOptions(mainRegion().getByLabelText('Vencimiento'), 'Vencidos')
    await waitFor(() => expect(tableRows('Lotes').map((row) => row[0])).toEqual(['L-1']))
    expect(router.state.location.search).toBe('?expiry=expired')
    await userEvent.selectOptions(mainRegion().getByLabelText('Vencimiento'), 'Vencen en 15 días o menos')
    await waitFor(() => expect(tableRows('Lotes').map((row) => row[0])).toEqual(['L-1', 'L-2']))
  })

  it('without INVENTORY_READ there is no access', async () => {
    await createBackend({ permissions: ['PRODUCTS_READ', 'COMPANY_READ'] })
    openScreen('/inventory/lots')
    await waitFor(() => expect(screen.queryByRole('table')).toBeNull())
    expect(screen.queryByLabelText('Buscar lote')).toBeNull()
  })

  it('the stock says what expired, only if there is any', async () => {
    await createBackend()
    openScreen('/inventory?q=leche')
    expect(await screen.findByRole('columnheader', { name: 'Vencido' })).toBeTruthy()
    // On hand, set aside, expired and left to sell.
    expect(tableRows('Existencias')[0].slice(2, 6)).toEqual(['35', '0', '5', '30'])
    cleanup()
    openScreen('/inventory?q=papel')
    await mainRegion().findByText('Papel bond A4')
    expect(screen.queryByRole('columnheader', { name: 'Vencido' })).toBeNull()
  })
})

describe('product', () => {
  it('controlled by lot it has no opening stock', async () => {
    const { sent } = await createBackend({ empty: true })
    openScreen('/products/new')
    await userEvent.type(await screen.findByLabelText(/^Nombre/), 'Yogur')
    await userEvent.selectOptions(screen.getByLabelText(/^Categoría/), mockCategoryId(1, 'FOOD_AND_BEVERAGES'))
    await userEvent.type(screen.getByLabelText(/^Precio de venta/), '60')
    await retypeText(screen.getByLabelText('Existencia inicial'), '8')
    await userEvent.selectOptions(screen.getByLabelText('Seguimiento'), 'Por lote y vencimiento')
    expect((screen.getByLabelText('Existencia inicial') as HTMLInputElement).readOnly).toBe(true)
    await clickButton(mainRegion(), 'Guardar artículo')
    await screen.findByText('Artículo registrado correctamente')
    expect(sent[0].body).toMatchObject({ tracking: 'LOT', trackInventory: true })
    expect(sent[0].body).not.toHaveProperty('initialStock')
  })

  it('with stock it cannot change, and its page shows its lots and what each movement moved', async () => {
    const { milk } = await createBackend()
    openScreen(`/products/${milk.id}/edit`)
    expect((await screen.findByLabelText<HTMLSelectElement>('Seguimiento')).disabled).toBe(true)
    cleanup()
    openScreen(`/products/${milk.id}?tab=inventory`)
    await waitFor(() => expect(tableRows('Lotes').map((row) => row[0])).toEqual(['L-1', 'L-2', 'L-3']))
    cleanup()
    openScreen(`/products/${milk.id}?tab=history`)
    await waitFor(() => expect(tableRows('Historial de existencias')[0][1]).toMatch(/^Ajuste: Conteo físicoLotes: L-3 \(vence .+\) \+20$/))
  })
})

describe('adjusting a lot', () => {
  const findStart = async (id: string) => {
    openScreen(`/products/${id}?tab=inventory`)
    await clickButton(mainRegion(), 'Ajustar existencias')
    return dialogRegion().findByLabelText(/^Lote/)
  }

  it('compares with that lot and only sends the date if it changes', async () => {
    const { milk, sent } = await createBackend()
    const lot = await findStart(milk.id)
    expect(optionsOf(lot).map((option) => option.split(' (')[0])).toEqual(['Selecciona un lote', 'L-1', 'L-2', 'L-3', 'Otro lote…'])
    await userEvent.selectOptions(lot, '=L-2')
    expect(dialogRegion().getByText('10', { selector: 'strong' })).toBeTruthy()
    await userEvent.selectOptions(dialogRegion().getByLabelText(/^Motivo/), 'COUNT')
    await userEvent.type(dialogRegion().getByLabelText(/^Existencias reales/), '9')
    await clickButton(dialogRegion(), 'Guardar ajuste')
    await screen.findByText('Ajuste AJU-000002 registrado')
    expect(sent[0].body.lines).toEqual([{ productId: milk.id, lot: 'L-2', expectedStock: '10', countedStock: '9' }])
  })

  it('another lot enters with its date, and a listed one is not repeated', async () => {
    const { milk, sent } = await createBackend()
    await userEvent.selectOptions(await findStart(milk.id), 'Otro lote…')
    await userEvent.selectOptions(dialogRegion().getByLabelText(/^Motivo/), 'COUNT')
    await userEvent.type(dialogRegion().getByLabelText(/^Existencias reales/), '4')
    await userEvent.type(dialogRegion().getByLabelText(/^Lote nuevo/), 'L-2')
    await userEvent.type(dialogRegion().getByLabelText('Fecha de vencimiento'), LATER)
    await clickButton(dialogRegion(), 'Guardar ajuste')
    expect(await dialogRegion().findByText('Este lote ya está en la lista')).toBeTruthy()
    await retypeText(dialogRegion().getByLabelText(/^Lote nuevo/), 'L-4')
    await clickButton(dialogRegion(), 'Guardar ajuste')
    await screen.findByText('Ajuste AJU-000002 registrado')
    expect(sent.map((request) => request.body.lines)).toEqual([[{ productId: milk.id, lot: 'L-4', expiresOn: LATER, expectedStock: '0', countedStock: '4' }]])
  })

  it('what is written off as expired must have expired', async () => {
    const { milk } = await createBackend()
    await userEvent.selectOptions(await findStart(milk.id), '=L-3')
    await userEvent.selectOptions(dialogRegion().getByLabelText(/^Motivo/), 'EXPIRED')
    await userEvent.type(dialogRegion().getByLabelText(/^Existencias reales/), '0')
    await userEvent.type(dialogRegion().getByLabelText(/^Explicación/), 'Revisión')
    await clickButton(dialogRegion(), 'Guardar ajuste')
    expect(await dialogRegion().findByText('Este lote no está vencido')).toBeTruthy()
  })
})

describe('physical count', () => {
  it('counts lot by lot, with the lots that were not known', async () => {
    const { milk, sent } = await createBackend()
    openScreen('/products/count?q=leche')
    await clickButton(mainRegion(), `Contar lotes de ${MILK}`)
    await userEvent.type(await dialogRegion().findByLabelText('Contado del lote L-1'), '0')
    await userEvent.type(dialogRegion().getByLabelText('Contado del lote L-3'), 'x')
    await clickButton(dialogRegion(), '+ Añadir lote')
    await userEvent.type(dialogRegion().getByLabelText(/^Lote nuevo/), 'L-9')
    await userEvent.type(dialogRegion().getByLabelText('Fecha de vencimiento'), LATER)
    await clickButton(dialogRegion(), 'Añadir al conteo')
    // The invalid quantity and the missing one.
    expect(dialogRegion().getAllByText('Debe ser una cantidad válida, mayor o igual que 0')).toHaveLength(2)
    await retypeText(dialogRegion().getByLabelText('Contado del lote L-3'), '')
    await userEvent.type(dialogRegion().getByLabelText(/^Cantidad contada/), '7')
    await clickButton(dialogRegion(), 'Añadir al conteo')
    expect(mainRegion().getByText('2 lotes contados')).toBeTruthy()
    expect(tableRows('Resumen del conteo').map((row) => row.slice(0, 4))).toEqual([
      [`${milk.sku} · ${MILK} · L-1`, '5', '0', '−5'], [`${milk.sku} · ${MILK} · L-9`, '0', '7', '+7'],
    ])
    await clickButton(mainRegion(), 'Registrar conteo')
    await screen.findByText(/^Conteo AJU-000002 registrado\. Productos contados: 1\./)
    expect(sent[0].body.lines).toEqual([
      { productId: milk.id, lot: 'L-1', expectedStock: '5', countedStock: '0' },
      { productId: milk.id, lot: 'L-9', expiresOn: LATER, expectedStock: '0', countedStock: '7' },
    ])
  })
})

describe('reception', () => {
  async function pendingPurchase(productId: string) {
    const { items: [supplier] } = await callApi<{ items: { id: string }[] }>('GET', '/suppliers?status=ACTIVE')
    return callApi<PurchaseDetail>('POST', '/purchases', {
      type: 'PURCHASE', status: 'REGISTERED', supplierId: supplier.id, receiptType: 'OTRO', documentDate: TODAY, paymentCondition: 'CREDIT',
      dueDate: LATER, receptionStatus: 'PENDING', costType: 'COST_OF_SALES',
      lines: [{ productId, quantity: '12', unitCost: '50.00', itbisRate: '0.00' }],
    })
  }

  it('asks for the lot, and what arrived in two lots goes in two lines', async () => {
    const { milk, sent } = await createBackend({ empty: true })
    const purchase = await pendingPurchase(milk.id)
    sent.length = 0
    openScreen(`/purchases/${purchase.id}?tab=receptions`)
    await clickButton(mainRegion(), 'Registrar recepción')
    await dialogRegion().findByRole('group', { name: `Lotes de ${MILK}` })
    await clickButton(dialogRegion(), 'Registrar recepción')
    expect(await dialogRegion().findByText('Escribe el lote')).toBeTruthy()
    await userEvent.type(dialogRegion().getByLabelText(/^Lote 1/), 'A-1')
    await userEvent.type(dialogRegion().getByLabelText('Vencimiento del lote 1'), SOON)
    await retypeText(dialogRegion().getByLabelText('Cantidad del lote 1'), '8')
    await clickButton(dialogRegion(), `+ Otro lote (${MILK})`)
    await userEvent.type(dialogRegion().getByLabelText(/^Lote 2/), 'A-1')
    await userEvent.type(dialogRegion().getByLabelText('Cantidad del lote 2'), '5')
    await clickButton(dialogRegion(), 'Registrar recepción')
    expect(await dialogRegion().findByText('Este lote ya está arriba')).toBeTruthy()
    // Between the two they cannot go over what is pending.
    expect(dialogRegion().getByText('Supera lo pendiente: 12')).toBeTruthy()
    await retypeText(dialogRegion().getByLabelText(/^Lote 2/), 'A-2')
    await retypeText(dialogRegion().getByLabelText('Cantidad del lote 2'), '4')
    await clickButton(dialogRegion(), 'Registrar recepción')
    await screen.findByText(/^Recepción RCP-000001 registrada\./)
    expect(sent.map((request) => request.body.lines)).toEqual([[
      { productId: milk.id, quantity: '8', lot: 'A-1', expiresOn: SOON }, { productId: milk.id, quantity: '4', lot: 'A-2' },
    ]])
    await waitFor(() => expect(tableRows('Entregas recibidas')[0][2]).toMatch(new RegExp(`^8 × ${MILK} · A-1 \\(vence .+\\), 4 × ${MILK} · A-2$`)))
  })

  it('if the product cannot be read, it asks for the lot when the server requires it', async () => {
    const { milk } = await createBackend({ empty: true })
    const purchase = await pendingPurchase(milk.id)
    server.use(http.get(apiUrl(`/companies/1/products/${milk.id}`), () => fail(500)))
    server.use(http.post(apiUrl(`/companies/1/purchases/${purchase.id}/receptions`), () => fail(400, 'Error de validación', 'lines[0].lot: Indica el lote'), { once: true }))
    openScreen(`/purchases/${purchase.id}?tab=receptions`)
    await clickButton(mainRegion(), 'Registrar recepción')
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Registrar recepción' }))
    expect(await dialogRegion().findByText('Indica el lote')).toBeTruthy()
    expect(dialogRegion().getByLabelText(/^Lote 1/)).toBeTruthy()
  })
})

describe('invoice', () => {
  it('the lot can be chosen among those that can be sold; without choosing, the server decides', async () => {
    const { milk, sent } = await createBackend()
    openScreen('/invoices/new')
    const item = await screen.findByLabelText(/^Producto o servicio/)
    await waitFor(() => expect(optionsOf(item).some((option) => option.includes(MILK))).toBe(true))
    expect(screen.queryByLabelText('Lote')).toBeNull()
    await userEvent.selectOptions(item, milk.id)
    const lot = await screen.findByLabelText('Lote')
    await waitFor(() => expect(optionsOf(lot)).toHaveLength(3))
    expect(optionsOf(lot)[0]).toBe('El que vence primero')
    expect(optionsOf(lot)[1]).toMatch(/^L-2 \(vence .+\) · 10 para vender$/)
    // What expired does not count.
    expect(await screen.findByText('Disponible: 30')).toBeTruthy()
    await userEvent.selectOptions(lot, 'L-3')
    const customer = screen.getByLabelText<HTMLSelectElement>(/^Cliente/)
    await waitFor(() => expect(customer.options.length).toBeGreaterThan(1))
    await userEvent.selectOptions(customer, customer.options[1].value)
    await clickButton(mainRegion(), 'Guardar borrador')
    await waitFor(() => expect(sent).toHaveLength(1))
    expect((sent[0].body.lines as Json[])[0]).toMatchObject({ productId: milk.id, lot: 'L-3' })
    expect(await screen.findByText('Lote: L-3')).toBeTruthy()
  })
})

describe('transfer', () => {
  it('each product can say its lot', async () => {
    const { milk, sent } = await createBackend()
    const branch = await callApi<Warehouse>('POST', '/warehouses', { code: 'ALM-02', name: 'Sucursal Naco' })
    sent.length = 0
    const router = openScreen('/inventory/transfers/new?q=leche')
    await userEvent.type(await screen.findByLabelText(`Cantidad a enviar de ${MILK}`), '2')
    await userEvent.selectOptions(screen.getByLabelText(/^Almacén que recibe/), branch.id)
    const lot = await screen.findByLabelText(`Lote de ${MILK}`)
    await waitFor(() => expect(optionsOf(lot)).toHaveLength(3))
    await userEvent.selectOptions(lot, 'L-3')
    // Changing the quantity keeps the lot.
    await retypeText(screen.getByLabelText(`Cantidad a enviar de ${MILK}`), '3')
    await clickButton(mainRegion(), 'Guardar borrador')
    expect(await screen.findByText('Lote: L-3')).toBeTruthy()
    expect((sent[0].body as unknown as StockTransfer).lines).toEqual([{ productId: milk.id, quantity: '3', lot: 'L-3' }])
    expect(router.state.location.pathname).toMatch(/^\/inventory\/transfers\/.+/)
  })
})
