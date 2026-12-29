// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { RECEIPT_TITLE } from '@/features/invoices/Receipt'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { addToCart, cartTotals, changeOf, lineProblems, type SaleProduct } from './model/cart'
import { notFound } from './model/texts'

/** Punto de venta, sobre las rutas reales. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetInvoicesMock()
  resetCustomersMock()
  resetProductsMock()
  resetMovementsMock()
  localStorage.clear()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

const BILLER = ['SALES_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'CUSTOMERS_CREATE', 'PRODUCTS_READ', 'COMPANY_READ']
/** Archivador esencial: RD$ 210.00 más 18 %, 40 disponibles. */
const BINDER = '7460000001000'
const INVOICES = apiUrl('/companies/1/invoices')
const WALK_IN = '00000000-0000-4000-9000-0001ffffffff'

type Body = { customerId: string; receiptType: string; paymentMethod: string; lines: { productId: string; quantity: string }[] }

function setup({ permissions = BILLER, hasWalkIn = true } = {}) {
  const sent: { key: string | null; body: Body }[] = []
  const state = { hasWalkIn, imports: [] as unknown[] }
  const walkIn = { id: WALK_IN, customerType: 'INDIVIDUAL', fullName: 'Consumidor final', taxId: null, primaryPhone: null, paymentTerm: 'CASH',
    status: 'ACTIVE', outstandingBalance: null }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'BILLER', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    http.get(apiUrl('/companies/1/customers'), ({ request }) => {
      if (new URL(request.url).searchParams.get('q') !== 'Consumidor final') return undefined
      return ok({ items: state.hasWalkIn ? [walkIn] : [], page: 0, size: 100, totalElements: 0, totalPages: 0 })
    }),
    http.get(apiUrl(`/companies/1/customers/${WALK_IN}`), () => ok({ ...walkIn, fiscalReceiptType: 'FINAL_CONSUMER' })),
    http.post(apiUrl('/companies/1/customers/import'), async ({ request }) => {
      state.imports.push(await request.json())
      state.hasWalkIn = true
      return ok({ newCount: 1, existingRows: [] })
    }),
    http.post(INVOICES, async ({ request }) => {
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as Body })
    }),
    ...createInvoicesHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: ['/pos'] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, sent, state }
}

const scanField = () => screen.findByLabelText<HTMLInputElement>(/^Código de barras/)
const scan = async (code: string) => userEvent.type(await scanField(), `${code}{Enter}`)
const quantity = (name = 'Archivador esencial') => screen.findByLabelText<HTMLInputElement>(`Cantidad de ${name}`)
const charge = () => screen.getByRole<HTMLButtonElement>('button', { name: /^Cobrar/ })
const pay = async () => {
  await waitFor(() => expect(charge().disabled).toBe(false))
  // La empresa de ejemplo tiene dos cajas: no se propone ninguna.
  await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Cuenta/).options.length).toBeGreaterThan(1))
  await userEvent.selectOptions(screen.getByLabelText(/^Cuenta/), accountIdOf(1, 'GENERAL_CASH'))
  await userEvent.click(charge())
}
/** El mock de facturas solo conoce a los clientes de ejemplo. */
const pickKnownCustomer = async () => {
  const select = await screen.findByLabelText<HTMLSelectElement>(/^Cliente/)
  await waitFor(() => expect(select.options.length).toBeGreaterThan(1))
  await userEvent.selectOptions(select, select.options[1].value)
  return select.value
}

describe('reglas de la venta', () => {
  const product: SaleProduct = { id: 'a', name: 'A', sku: 'A-1', type: 'PRODUCT', price: '10.05', finalPrice: '11.86', taxRate: '18.00', taxExempt: false, currentStock: '2' }

  it('repetir un artículo suma uno; el total usa el redondeo de la factura', () => {
    const cart = addToCart(addToCart([], product), product)
    expect(cart).toEqual([{ product, quantity: '2' }])
    expect(cartTotals(cart)).toEqual({ subtotal: '20.10', discount: '0.00', itbis: '3.62', total: '23.72' })
  })

  it('no vende más de lo que hay ni cantidades inválidas', () => {
    const problems = (q: string, currentStock: string | null = '2') => lineProblems([{ product: { ...product, currentStock }, quantity: q }], 2)[0]
    expect(problems('2')).toBeNull()
    expect(problems('3')).toBe('Existencias insuficientes: disponibles 2')
    expect(problems('3', null)).toBeNull()
    expect([problems('0'), problems(''), problems('1.234')].every((p) => p !== null)).toBe(true)
  })

  it('cambio: exacto si no se escribe lo recibido, y nada si no alcanza', () => {
    expect([changeOf('', '23.72'), changeOf('50.00', '23.72'), changeOf('23.71', '23.72')]).toEqual(['0.00', '26.28', null])
  })
})

describe('punto de venta', () => {
  it('dos lecturas seguidas del mismo código suman dos, y se emite de contado a consumidor final', async () => {
    const { sent } = setup()
    await scan(BINDER)
    await scan(BINDER)
    await waitFor(async () => expect((await quantity()).value).toBe('2'))
    // 2 × 210.00 + 18 %.
    expect(charge().textContent).toBe('Cobrar RD$ 495.60')
    await pay()
    await waitFor(() => expect(sent).toHaveLength(1))
    expect(sent[0].key).toBeTruthy()
    expect(sent[0].body).toMatchObject({
      customerId: WALK_IN, receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CASH', paymentMethod: 'CASH', status: 'ISSUED',
      paymentAccount: accountIdOf(1, 'GENERAL_CASH'), lines: [{ quantity: '2', unitPrice: '210.00', itbisRate: '18.00' }],
    })
  })

  it('crea la ficha «Consumidor final» solo si falta', async () => {
    const { sent, state } = setup({ hasWalkIn: false })
    await scan(BINDER)
    await quantity()
    await pay()
    await waitFor(() => expect(sent).toHaveLength(1))
    expect(state.imports).toEqual([{ validateOnly: false, rows: [{ customerType: 'INDIVIDUAL', fullName: 'Consumidor final' }] }])
    expect(sent[0].body.customerId).toBe(WALK_IN)
  })

  it('calcula el cambio, muestra el recibo, lo imprime y empieza otra venta', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => {
      const copy = document.querySelector('[data-receipt-print]')
      expect(copy?.textContent).toContain('Archivador esencial')
      expect(document.querySelector('style[data-receipt-style]')?.textContent).toContain('size: 58mm')
    })
    setup()
    await scan(BINDER)
    await quantity()
    await pickKnownCustomer()
    await userEvent.type(screen.getByLabelText(/^Recibido/), '200')
    expect(await screen.findByText('Lo recibido no alcanza para el total')).toBeTruthy()
    expect(charge().disabled).toBe(true)
    await userEvent.clear(screen.getByLabelText(/^Recibido/))
    await userEvent.type(screen.getByLabelText(/^Recibido/), '300')
    await pay()

    const next = await screen.findByRole('button', { name: 'Nueva venta' })
    expect(within(screen.getByLabelText('Resultado')).getByText('RD$ 52.20')).toBeTruthy()
    const receipt = within(screen.getByRole('article', { name: 'Recibo' }))
    for (const text of ['Archivador esencial', '1 × 210.00 · ITBIS 18%', '247.80', '300.00', '52.20', 'Efectivo']) expect(receipt.getByText(text)).toBeTruthy()

    await userEvent.selectOptions(screen.getByLabelText('Ancho del papel'), '58')
    await userEvent.click(screen.getByRole('button', { name: RECEIPT_TITLE }))
    expect(print).toHaveBeenCalledOnce()
    window.dispatchEvent(new Event('afterprint'))
    expect(document.querySelector('[data-receipt-print], style[data-receipt-style]')).toBeNull()

    await userEvent.click(next)
    expect(document.activeElement).toBe(await scanField())
    // La caja elegida se mantiene.
    await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Cuenta/).value).toBe(accountIdOf(1, 'GENERAL_CASH')))
    expect(screen.queryByLabelText('Cantidad de Archivador esencial')).toBeNull()
  })

  it('sin código exacto busca por nombre y deja elegir; si no hay nada, lo dice', async () => {
    setup()
    await scan('Archivador')
    const options = within(await screen.findByRole('list', { name: 'Artículos encontrados' })).getAllByRole('button')
    expect(options.length).toBeGreaterThan(1)
    await userEvent.click(options.find((o) => o.textContent?.startsWith('Archivador esencial'))!)
    expect((await quantity()).value).toBe('1')
    await scan('999')
    expect(await screen.findByText(notFound('999'))).toBeTruthy()
  })

  it('no deja cobrar más de lo que hay', async () => {
    setup()
    await scan(BINDER)
    const input = await quantity()
    await userEvent.clear(input)
    await userEvent.type(input, '41')
    expect(await screen.findByText('Existencias insuficientes: disponibles 40')).toBeTruthy()
    expect(charge().disabled).toBe(true)
  })

  it('sin respuesta del servidor bloquea la venta y reintenta con la misma clave', async () => {
    const { sent } = setup()
    server.use(http.post(INVOICES, async ({ request }) => {
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as Body })
      return sent.length === 1
        ? HttpResponse.json({ success: false, message: 'Sin respuesta', data: null }, { status: 504 }) : undefined
    }))
    await scan(BINDER)
    await quantity()
    await pickKnownCustomer()
    await pay()
    const retry = await screen.findByRole('button', { name: 'Reintentar' })
    expect((await quantity()).disabled).toBe(true)
    expect((await scanField()).disabled).toBe(true)
    await userEvent.click(retry)
    await screen.findByRole('button', { name: 'Nueva venta' })
    expect(new Set(sent.map((s) => s.key)).size).toBe(1)
    expect(sent.at(-1)?.body).toEqual(sent[0].body)
  })

  it('el rechazo de una línea se ve junto a su artículo', async () => {
    setup()
    server.use(http.post(INVOICES, () => HttpResponse.json(
      { success: false, message: 'Error de validación', data: 'lines[0].quantity: Existencias insuficientes: disponibles 0' }, { status: 400 })))
    await scan(BINDER)
    await quantity()
    await pay()
    expect(await screen.findByText('Existencias insuficientes: disponibles 0')).toBeTruthy()
    expect(charge().disabled).toBe(true)
  })

  it('quien no factura no entra', async () => {
    setup({ permissions: ['INVOICES_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'PAYMENTS_CREATE', 'COMPANY_READ'] })
    expect(await screen.findByText('Sin acceso')).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Punto de venta' })).toBeNull()
  })
})
