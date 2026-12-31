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
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import type { PurchaseDetail } from '@/features/purchases/model/types'
import type { ProductDetail } from '@/features/products/model/types'
import type { Warehouse } from '@/features/warehouses/api/warehousesApi'
import type { StockTransfer } from './api/transfersApi'
import { expiresUntil, expiryStatus, lotWithDate } from './model/lots'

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

const line = (productId: string, lot: string, countedStock: string, expiresOn?: string) => ({ productId, lot, expectedStock: '0', countedStock, ...(expiresOn && { expiresOn }) })

/** The backend, with a milk that has 5 expired, 10 that expire soon and 20 that expire later, unless `empty`. */
async function backend({ permissions = ALL, empty = false }: { permissions?: string[]; empty?: boolean } = {}) {
  const handlers = [
    ...createInvoicesHandlers({ latencyMs: 0 }), ...createPurchasesHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }), ...createProductsHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
  ]
  server.use(...handlers)
  const milk = await callApi<ProductDetail>('POST', '/products', {
    type: 'PRODUCT', name: MILK, category: 'FOOD_AND_BEVERAGES', unit: 'UNIT', cost: '50.00', price: '80.00', taxRate: '0.00', taxExempt: true,
    trackInventory: true, tracking: 'LOT', minStock: '5', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
  })
  if (!empty) {
    await callApi('POST', '/products/stock-adjustments', {
      reason: 'COUNT', notes: null, lines: [line(milk.id, 'L-2', '10', SOON), line(milk.id, 'L-1', '5', PAST), line(milk.id, 'L-3', '20', LATER)],
    })
  }
  const sent: { path: string; body: Json }[] = []
  const capture = async ({ request }: { request: Request }) => {
    sent.push({ path: new URL(request.url).pathname.replace(/^.*\/companies\/1/, ''), body: await request.clone().json() as Json })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/*'), capture),
    http.put(apiUrl('/companies/1/*'), capture),
    ...handlers,
  )
  return { milk, sent }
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
const retype = async (input: HTMLElement, text: string) => {
  await userEvent.clear(input)
  if (text) await userEvent.type(input, text)
}
const optionsOf = (select: HTMLElement) => [...(select as HTMLSelectElement).options].map((o) => o.text)
const click = async (scope: ReturnType<typeof main>, name: string) => userEvent.click(await scope.findByRole('button', { name }))

describe('expiry', () => {
  it('on its last day it can still be sold, and it is marked from 30 days before', () => {
    const labels = (date: string | null) => expiryStatus(date, 30, '2026-12-31').label
    expect([null, '2026-12-30', '2026-12-31', '2027-01-01', '2027-01-30', '2027-01-31'].map(labels))
      .toEqual(['No vence', 'Vencido', 'Vence hoy', 'Vence en 1 día', 'Vence en 30 días', 'Vigente'])
    expect([expiresUntil('expired', '2026-12-31'), expiresUntil('15', '2026-12-31')]).toEqual(['2026-12-30', '2027-01-15'])
    expect([lotWithDate({ lot: null, expiresOn: null }), lotWithDate({ lot: 'A', expiresOn: null })]).toEqual(['Sin lote', 'A'])
  })
})

describe('list of lots', () => {
  it('what expires first at the top, and it filters by expiry', async () => {
    await backend()
    const router = open('/inventory')
    await userEvent.click(await screen.findByRole('link', { name: 'Lotes' }))
    await waitFor(() => expect(rows('Lotes').map((r) => [r[0], r[1], r[3], r[6]])).toEqual([
      ['L-1', MILK, '5', 'Vencido'], ['L-2', MILK, '10', 'Vence en 10 días'], ['L-3', MILK, '20', 'Vigente'],
    ]))
    await userEvent.selectOptions(main().getByLabelText('Vencimiento'), 'Vencidos')
    await waitFor(() => expect(rows('Lotes').map((r) => r[0])).toEqual(['L-1']))
    expect(router.state.location.search).toBe('?expiry=expired')
    await userEvent.selectOptions(main().getByLabelText('Vencimiento'), 'Vencen en 15 días o menos')
    await waitFor(() => expect(rows('Lotes').map((r) => r[0])).toEqual(['L-1', 'L-2']))
  })

  it('without INVENTORY_READ there is no access', async () => {
    await backend({ permissions: ['PRODUCTS_READ', 'COMPANY_READ'] })
    open('/inventory/lots')
    await waitFor(() => expect(screen.queryByRole('table')).toBeNull())
    expect(screen.queryByLabelText('Buscar lote')).toBeNull()
  })

  it('the stock says what expired, only if there is any', async () => {
    await backend()
    open('/inventory?q=leche')
    expect(await screen.findByRole('columnheader', { name: 'Vencido' })).toBeTruthy()
    // On hand, set aside, expired and left to sell.
    expect(rows('Existencias')[0].slice(2, 6)).toEqual(['35', '0', '5', '30'])
    cleanup()
    open('/inventory?q=papel')
    await main().findByText('Papel bond A4')
    expect(screen.queryByRole('columnheader', { name: 'Vencido' })).toBeNull()
  })
})

describe('product', () => {
  it('controlled by lot it has no opening stock', async () => {
    const { sent } = await backend({ empty: true })
    open('/products/new')
    await userEvent.type(await screen.findByLabelText(/^Nombre/), 'Yogur')
    await userEvent.selectOptions(screen.getByLabelText(/^Categoría/), 'FOOD_AND_BEVERAGES')
    await userEvent.type(screen.getByLabelText(/^Precio de venta/), '60')
    await retype(screen.getByLabelText('Existencia inicial'), '8')
    await userEvent.selectOptions(screen.getByLabelText('Seguimiento'), 'Por lote y vencimiento')
    expect((screen.getByLabelText('Existencia inicial') as HTMLInputElement).readOnly).toBe(true)
    await click(main(), 'Guardar artículo')
    await screen.findByText('Artículo registrado correctamente')
    expect(sent[0].body).toMatchObject({ tracking: 'LOT', trackInventory: true })
    expect(sent[0].body).not.toHaveProperty('initialStock')
  })

  it('with stock it cannot change, and its page shows its lots and what each movement moved', async () => {
    const { milk } = await backend()
    open(`/products/${milk.id}/edit`)
    expect((await screen.findByLabelText<HTMLSelectElement>('Seguimiento')).disabled).toBe(true)
    cleanup()
    open(`/products/${milk.id}?tab=inventory`)
    await waitFor(() => expect(rows('Lotes').map((r) => r[0])).toEqual(['L-1', 'L-2', 'L-3']))
    cleanup()
    open(`/products/${milk.id}?tab=history`)
    await waitFor(() => expect(rows('Historial de existencias')[0][1]).toMatch(/^Ajuste: Conteo físicoLotes: L-3 \(vence .+\) \+20$/))
  })
})

describe('adjusting a lot', () => {
  const start = async (id: string) => {
    open(`/products/${id}?tab=inventory`)
    await click(main(), 'Ajustar existencias')
    return dialog().findByLabelText(/^Lote/)
  }

  it('compares with that lot and only sends the date if it changes', async () => {
    const { milk, sent } = await backend()
    const lot = await start(milk.id)
    expect(optionsOf(lot).map((o) => o.split(' (')[0])).toEqual(['Selecciona un lote', 'L-1', 'L-2', 'L-3', 'Otro lote…'])
    await userEvent.selectOptions(lot, '=L-2')
    expect(dialog().getByText('10', { selector: 'strong' })).toBeTruthy()
    await userEvent.selectOptions(dialog().getByLabelText(/^Motivo/), 'COUNT')
    await userEvent.type(dialog().getByLabelText(/^Existencias reales/), '9')
    await click(dialog(), 'Guardar ajuste')
    await screen.findByText('Ajuste AJU-000002 registrado')
    expect(sent[0].body.lines).toEqual([{ productId: milk.id, lot: 'L-2', expectedStock: '10', countedStock: '9' }])
  })

  it('another lot enters with its date, and a listed one is not repeated', async () => {
    const { milk, sent } = await backend()
    await userEvent.selectOptions(await start(milk.id), 'Otro lote…')
    await userEvent.selectOptions(dialog().getByLabelText(/^Motivo/), 'COUNT')
    await userEvent.type(dialog().getByLabelText(/^Existencias reales/), '4')
    await userEvent.type(dialog().getByLabelText(/^Lote nuevo/), 'L-2')
    await userEvent.type(dialog().getByLabelText('Fecha de vencimiento'), LATER)
    await click(dialog(), 'Guardar ajuste')
    expect(await dialog().findByText('Este lote ya está en la lista')).toBeTruthy()
    await retype(dialog().getByLabelText(/^Lote nuevo/), 'L-4')
    await click(dialog(), 'Guardar ajuste')
    await screen.findByText('Ajuste AJU-000002 registrado')
    expect(sent.map((s) => s.body.lines)).toEqual([[{ productId: milk.id, lot: 'L-4', expiresOn: LATER, expectedStock: '0', countedStock: '4' }]])
  })

  it('what is written off as expired must have expired', async () => {
    const { milk } = await backend()
    await userEvent.selectOptions(await start(milk.id), '=L-3')
    await userEvent.selectOptions(dialog().getByLabelText(/^Motivo/), 'EXPIRED')
    await userEvent.type(dialog().getByLabelText(/^Existencias reales/), '0')
    await userEvent.type(dialog().getByLabelText(/^Explicación/), 'Revisión')
    await click(dialog(), 'Guardar ajuste')
    expect(await dialog().findByText('Este lote no está vencido')).toBeTruthy()
  })
})

describe('physical count', () => {
  it('counts lot by lot, with the lots that were not known', async () => {
    const { milk, sent } = await backend()
    open('/products/count?q=leche')
    await click(main(), `Contar lotes de ${MILK}`)
    await userEvent.type(await dialog().findByLabelText('Contado del lote L-1'), '0')
    await userEvent.type(dialog().getByLabelText('Contado del lote L-3'), 'x')
    await click(dialog(), '+ Añadir lote')
    await userEvent.type(dialog().getByLabelText(/^Lote nuevo/), 'L-9')
    await userEvent.type(dialog().getByLabelText('Fecha de vencimiento'), LATER)
    await click(dialog(), 'Añadir al conteo')
    // The invalid quantity and the missing one.
    expect(dialog().getAllByText('Debe ser una cantidad válida, mayor o igual que 0')).toHaveLength(2)
    await retype(dialog().getByLabelText('Contado del lote L-3'), '')
    await userEvent.type(dialog().getByLabelText(/^Cantidad contada/), '7')
    await click(dialog(), 'Añadir al conteo')
    expect(main().getByText('2 lotes contados')).toBeTruthy()
    expect(rows('Resumen del conteo').map((r) => r.slice(0, 4))).toEqual([
      [`${milk.sku} · ${MILK} · L-1`, '5', '0', '−5'], [`${milk.sku} · ${MILK} · L-9`, '0', '7', '+7'],
    ])
    await click(main(), 'Registrar conteo')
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
    const { milk, sent } = await backend({ empty: true })
    const purchase = await pendingPurchase(milk.id)
    sent.length = 0
    open(`/purchases/${purchase.id}?tab=receptions`)
    await click(main(), 'Registrar recepción')
    await dialog().findByRole('group', { name: `Lotes de ${MILK}` })
    await click(dialog(), 'Registrar recepción')
    expect(await dialog().findByText('Escribe el lote')).toBeTruthy()
    await userEvent.type(dialog().getByLabelText(/^Lote 1/), 'A-1')
    await userEvent.type(dialog().getByLabelText('Vencimiento del lote 1'), SOON)
    await retype(dialog().getByLabelText('Cantidad del lote 1'), '8')
    await click(dialog(), `+ Otro lote (${MILK})`)
    await userEvent.type(dialog().getByLabelText(/^Lote 2/), 'A-1')
    await userEvent.type(dialog().getByLabelText('Cantidad del lote 2'), '5')
    await click(dialog(), 'Registrar recepción')
    expect(await dialog().findByText('Este lote ya está arriba')).toBeTruthy()
    // Between the two they cannot go over what is pending.
    expect(dialog().getByText('Supera lo pendiente: 12')).toBeTruthy()
    await retype(dialog().getByLabelText(/^Lote 2/), 'A-2')
    await retype(dialog().getByLabelText('Cantidad del lote 2'), '4')
    await click(dialog(), 'Registrar recepción')
    await screen.findByText(/^Recepción RCP-000001 registrada\./)
    expect(sent.map((s) => s.body.lines)).toEqual([[
      { productId: milk.id, quantity: '8', lot: 'A-1', expiresOn: SOON }, { productId: milk.id, quantity: '4', lot: 'A-2' },
    ]])
    await waitFor(() => expect(rows('Entregas recibidas')[0][2]).toMatch(new RegExp(`^8 × ${MILK} · A-1 \\(vence .+\\), 4 × ${MILK} · A-2$`)))
  })

  it('if the product cannot be read, it asks for the lot when the server requires it', async () => {
    const { milk } = await backend({ empty: true })
    const purchase = await pendingPurchase(milk.id)
    server.use(http.get(apiUrl(`/companies/1/products/${milk.id}`), () => fail(500)))
    server.use(http.post(apiUrl(`/companies/1/purchases/${purchase.id}/receptions`), () => fail(400, 'Error de validación', 'lines[0].lot: Indica el lote'), { once: true }))
    open(`/purchases/${purchase.id}?tab=receptions`)
    await click(main(), 'Registrar recepción')
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Registrar recepción' }))
    expect(await dialog().findByText('Indica el lote')).toBeTruthy()
    expect(dialog().getByLabelText(/^Lote 1/)).toBeTruthy()
  })
})

describe('invoice', () => {
  it('the lot can be chosen among those that can be sold; without choosing, the server decides', async () => {
    const { milk, sent } = await backend()
    open('/invoices/new')
    const item = await screen.findByLabelText(/^Producto o servicio/)
    await waitFor(() => expect(optionsOf(item).some((o) => o.includes(MILK))).toBe(true))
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
    await click(main(), 'Guardar borrador')
    await waitFor(() => expect(sent).toHaveLength(1))
    expect((sent[0].body.lines as Json[])[0]).toMatchObject({ productId: milk.id, lot: 'L-3' })
    expect(await screen.findByText('Lote: L-3')).toBeTruthy()
  })
})

describe('transfer', () => {
  it('each product can say its lot', async () => {
    const { milk, sent } = await backend()
    const branch = await callApi<Warehouse>('POST', '/warehouses', { code: 'ALM-02', name: 'Sucursal Naco' })
    sent.length = 0
    const router = open('/inventory/transfers/new?q=leche')
    await userEvent.type(await screen.findByLabelText(`Cantidad a enviar de ${MILK}`), '2')
    await userEvent.selectOptions(screen.getByLabelText(/^Almacén que recibe/), branch.id)
    const lot = await screen.findByLabelText(`Lote de ${MILK}`)
    await waitFor(() => expect(optionsOf(lot)).toHaveLength(3))
    await userEvent.selectOptions(lot, 'L-3')
    // Changing the quantity keeps the lot.
    await retype(screen.getByLabelText(`Cantidad a enviar de ${MILK}`), '3')
    await click(main(), 'Guardar borrador')
    expect(await screen.findByText('Lote: L-3')).toBeTruthy()
    expect((sent[0].body as unknown as StockTransfer).lines).toEqual([{ productId: milk.id, quantity: '3', lot: 'L-3' }])
    expect(router.state.location.pathname).toMatch(/^\/inventory\/transfers\/.+/)
  })
})
