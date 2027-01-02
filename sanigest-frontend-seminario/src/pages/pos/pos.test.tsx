// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { RECEIPT_TITLE } from '@/constants/invoices'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { accountIdOf, createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { addMockPriceList, assignMockPriceList } from '@/mocks/priceLists'
import { createProductsHandlers, resetProductsMock, setMockUnits } from '@/mocks/products'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { addToCart, cartTotals, changeOf, changeUnit, lineProblems, withPrices, type SaleProduct } from '@/services/pos/cart'
import { alreadyRegistered, CREDIT_TITLE, NEEDS_NAME, notFound } from '@/constants/pos'

/** Point of sale, on the real routes. */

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
/** Archivador esencial: RD$ 210.00 plus 18 %, 40 available. */
const BINDER = '7460000001000'
const INVOICES = apiUrl('/companies/1/invoices')
const WALK_IN = '00000000-0000-4000-9000-0001ffffffff'

type InvoiceRequestBody = { customerId: string; receiptType: string; paymentMethod: string; lines: { productId: string; quantity: string }[] }

function setup({ permissions = BILLER, hasWalkIn = true } = {}) {
  const sent: { key: string | null; body: InvoiceRequestBody }[] = []
  const state = { hasWalkIn, imports: [] as unknown[] }
  const walkIn = { id: WALK_IN, customerType: 'INDIVIDUAL', fullName: 'Consumidor final', taxId: null, primaryPhone: null, paymentTerm: 'CASH',
    status: 'ACTIVE', outstandingBalance: null }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'BILLER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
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
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as InvoiceRequestBody })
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
const scanCode = async (code: string) => userEvent.type(await scanField(), `${code}{Enter}`)
const findQuantity = (name = 'Archivador esencial') => screen.findByLabelText<HTMLInputElement>(`Cantidad de ${name}`)
const getCharge = () => screen.getByRole<HTMLButtonElement>('button', { name: /^Cobrar/ })
const payAndCharge = async () => {
  await waitFor(() => expect(getCharge().disabled).toBe(false))
  // The sample company has two cash accounts: none is suggested.
  await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Cuenta/).options.length).toBeGreaterThan(1))
  await userEvent.selectOptions(screen.getByLabelText(/^Cuenta/), accountIdOf(1, 'GENERAL_CASH'))
  await userEvent.click(getCharge())
}
/** The invoice mock only knows the sample customers. */
const pickKnownCustomer = async () => {
  const select = await screen.findByLabelText<HTMLSelectElement>(/^Cliente/)
  await waitFor(() => expect(select.options.length).toBeGreaterThan(1))
  await userEvent.selectOptions(select, select.options[1].value)
  return select.value
}

describe('sale rules', () => {
  const product: SaleProduct = { id: 'a', name: 'A', sku: 'A-1', type: 'PRODUCT', cost: '8.00', price: '10.05', finalPrice: '11.86', taxRate: '18.00', taxExempt: false, currentStock: '2', tracking: 'NONE', unit: 'UNIT', units: [] }

  it("repeating an item adds one; the total uses the invoice's rounding", () => {
    const cart = addToCart(addToCart([], product), product)
    expect(cart).toEqual([{ product, quantity: '2' }])
    expect(cartTotals(cart)).toEqual({ subtotal: '20.10', discount: '0.00', itbis: '3.62', total: '23.72' })
  })

  it('does not sell more than there is, nor invalid quantities', () => {
    const problemsInCart = (searchText: string, currentStock: string | null = '2') => lineProblems([{ product: { ...product, currentStock }, quantity: searchText }], 2)[0]
    expect(problemsInCart('2')).toBeNull()
    expect(problemsInCart('3')).toBe('Existencias insuficientes: disponibles 2')
    expect(problemsInCart('3', null)).toBeNull()
    expect(lineProblems([{ product: { ...product, currentStock: '2' }, quantity: '3' }], 2, true)).toEqual([null])
    expect([problemsInCart('0'), problemsInCart(''), problemsInCart('1.234')].every((part) => part !== null)).toBe(true)
  })

  it('a box is another line, at the price of what it holds, and the stock is shared', () => {
    const box = { unit: 'BOX', factor: '12', barcode: '746B', forSale: true, forPurchase: true } as const
    const boxed = { ...product, currentStock: '24', units: [box] }
    const cart = addToCart(addToCart(addToCart([], boxed), boxed, undefined, box), boxed, undefined, box)
    expect(cart.map(({ unit, quantity }) => [unit, quantity])).toEqual([[undefined, '1'], ['BOX', '2']])
    expect(cartTotals(withPrices(cart, {})).subtotal).toBe('251.25')
    expect(cartTotals(withPrices(cart, { a: { unitPrice: '10.00' } })).subtotal).toBe('250.00')
    // 25 are requested and there are 24, which are 2 boxes.
    expect(lineProblems(cart, 2)).toEqual(['Existencias insuficientes: disponibles 24', 'Existencias insuficientes: disponibles 2'])
    expect(changeUnit(cart, 'a:BOX', undefined).map(({ unit, quantity }) => [unit, quantity])).toEqual([[undefined, '3']])
    expect(changeUnit(cart, 'a:UNIT', box).map(({ unit, quantity }) => [unit, quantity])).toEqual([['BOX', '3']])
  })

  it('change: exact if the received amount is not typed, and nothing if it is not enough', () => {
    expect([changeOf('', '23.72'), changeOf('50.00', '23.72'), changeOf('23.71', '23.72')]).toEqual(['0.00', '26.28', null])
  })
})

describe('point of sale', () => {
  it('two scans in a row of the same code add up to two, and it is issued in cash to final consumer', async () => {
    const { sent } = setup()
    await scanCode(BINDER)
    await scanCode(BINDER)
    await waitFor(async () => expect((await findQuantity()).value).toBe('2'))
    // 2 × 210.00 + 18 %.
    expect(getCharge().textContent).toBe('Cobrar RD$ 495.60')
    await payAndCharge()
    await waitFor(() => expect(sent).toHaveLength(1))
    expect(sent[0].key).toBeTruthy()
    expect(sent[0].body).toMatchObject({
      customerId: WALK_IN, receiptType: 'CONSUMIDOR_FINAL', paymentCondition: 'CASH', paymentMethod: 'CASH', status: 'ISSUED',
      paymentAccount: accountIdOf(1, 'GENERAL_CASH'), lines: [{ quantity: '2', unitPrice: '210.00', itbisRate: '18.00' }],
    })
  })

  it('the barcode of the box sells a box and the one of the unit, a unit', async () => {
    resetProductsMock()
    setMockUnits(1, '00000000-0000-4000-a000-000100000006', [
      { unit: 'BOX', factor: '12', barcode: '746-BOX', forSale: true, forPurchase: true },
      { unit: 'PACKAGE', factor: '6', barcode: '746-PACK', forSale: false, forPurchase: true },
    ])
    const { sent } = setup()
    await scanCode('746-box')
    expect((await findQuantity('Archivador esencial · Caja de 12')).value).toBe('1')
    await scanCode(BINDER)
    expect((await findQuantity()).value).toBe('1')
    // 13 × 210.00 + 18 %.
    expect(getCharge().textContent).toBe('Cobrar RD$ 3,221.40')
    await scanCode('746-PACK')
    expect(await screen.findByText('«Archivador esencial» no se vende en Paquete de 6.')).toBeTruthy()
    await pickKnownCustomer()
    await payAndCharge()
    await screen.findByRole('button', { name: 'Nueva venta' })
    expect(sent[0].body.lines).toMatchObject([{ unit: 'BOX', quantity: '1', unitPrice: '2520.00' }, { quantity: '1', unitPrice: '210.00' }])
    expect(sent[0].body.lines[1]).not.toHaveProperty('unit')
    expect(screen.queryByText(/El total cambió/)).toBeNull()
  })

  it("charges the price of the customer's list, like the invoice", async () => {
    const { sent } = setup()
    const binder = { productId: '', quantity: '1' }
    await scanCode(BINDER)
    await findQuantity()
    const customerId = await pickKnownCustomer()
    await payAndCharge()
    await screen.findByRole('button', { name: 'Nueva venta' })
    binder.productId = sent[0].body.lines[0].productId
    assignMockPriceList(1, customerId, addMockPriceList(1, {
      name: 'Mayoristas', active: true, customerCategories: [], items: [{ productId: binder.productId, fixedPrice: '100.00', minQuantity: '2' }],
    }).id)

    await userEvent.click(screen.getByRole('button', { name: 'Nueva venta' }))
    await scanCode(BINDER)
    await findQuantity()
    await pickKnownCustomer()
    await waitFor(() => expect(getCharge().textContent).toContain('247.80'))
    expect(screen.queryByText('Mayoristas')).toBeNull()
    await scanCode(BINDER)
    await screen.findByText('Mayoristas')
    await waitFor(() => expect(getCharge().textContent).toContain('236.00'))
    await payAndCharge()
    await screen.findByRole('button', { name: 'Nueva venta' })
    expect(screen.queryByText(/El total cambió/)).toBeNull()
    expect(screen.getByLabelText('Resultado').textContent).toContain('236.00')
  })

  it('warns, without stopping the sale, when the price is below the cost', async () => {
    const { sent } = setup()
    await scanCode(BINDER)
    await findQuantity()
    expect(screen.queryByText(/por debajo del costo/)).toBeNull()
    const customerId = await pickKnownCustomer()
    await payAndCharge()
    await userEvent.click(await screen.findByRole('button', { name: 'Nueva venta' }))
    assignMockPriceList(1, customerId, addMockPriceList(1, {
      name: 'Liquidación', active: true, customerCategories: [], items: [{ productId: sent[0].body.lines[0].productId, fixedPrice: '1.00' }],
    }).id)
    await scanCode(BINDER)
    // Another quantity: the prices of one unit are the ones already asked for.
    await scanCode(BINDER)
    await findQuantity()
    await pickKnownCustomer()
    await screen.findByText(/^Se vende a RD\$ 1\.00 sin ITBIS, por debajo del costo/)
    await payAndCharge()
    await screen.findByRole('button', { name: 'Nueva venta' })
  })

  it('creates the «Consumidor final» record only if missing', async () => {
    const { sent, state } = setup({ hasWalkIn: false })
    await scanCode(BINDER)
    await findQuantity()
    await payAndCharge()
    await waitFor(() => expect(sent).toHaveLength(1))
    expect(state.imports).toEqual([{ validateOnly: false, rows: [{ customerType: 'INDIVIDUAL', fullName: 'Consumidor final' }] }])
    expect(sent[0].body.customerId).toBe(WALK_IN)
  })

  it('calculates the change, shows the receipt, prints it and starts another sale', async () => {
    const print = vi.spyOn(window, 'print').mockImplementation(() => {
      const copy = document.querySelector('[data-receipt-print]')
      expect(copy?.textContent).toContain('Archivador esencial')
      expect(document.querySelector('style[data-receipt-style]')?.textContent).toContain('size: 58mm')
    })
    setup()
    await scanCode(BINDER)
    await findQuantity()
    await pickKnownCustomer()
    await userEvent.type(screen.getByLabelText(/^Recibido/), '200')
    expect(await screen.findByText('Lo recibido no alcanza para el total')).toBeTruthy()
    expect(getCharge().disabled).toBe(true)
    await userEvent.clear(screen.getByLabelText(/^Recibido/))
    await userEvent.type(screen.getByLabelText(/^Recibido/), '300')
    await payAndCharge()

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
    // The chosen cash account is kept.
    await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Cuenta/).value).toBe(accountIdOf(1, 'GENERAL_CASH')))
    expect(screen.queryByLabelText('Cantidad de Archivador esencial')).toBeNull()
  })

  it('without an exact code it searches by name and lets you choose; if there is nothing, it says so', async () => {
    setup()
    await scanCode('Archivador')
    const options = within(await screen.findByRole('list', { name: 'Artículos encontrados' })).getAllByRole('button')
    expect(options.length).toBeGreaterThan(1)
    await userEvent.click(options.find((option) => option.textContent?.startsWith('Archivador esencial'))!)
    expect((await findQuantity()).value).toBe('1')
    await scanCode('999')
    expect(await screen.findByText(notFound('999'))).toBeTruthy()
  })

  it('does not allow charging for more than there is', async () => {
    setup()
    await scanCode(BINDER)
    const input = await findQuantity()
    await userEvent.clear(input)
    await userEvent.type(input, '41')
    expect(await screen.findByText('Existencias insuficientes: disponibles 40')).toBeTruthy()
    expect(getCharge().disabled).toBe(true)
  })

  it('without a response from the server it locks the sale and retries with the same key', async () => {
    const { sent } = setup()
    server.use(http.post(INVOICES, async ({ request }) => {
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as InvoiceRequestBody })
      return sent.length === 1
        ? HttpResponse.json({ success: false, message: 'Sin respuesta', data: null }, { status: 504 }) : undefined
    }))
    await scanCode(BINDER)
    await findQuantity()
    await pickKnownCustomer()
    await payAndCharge()
    const retry = await screen.findByRole('button', { name: 'Reintentar' })
    expect((await findQuantity()).disabled).toBe(true)
    expect((await scanField()).disabled).toBe(true)
    await userEvent.click(retry)
    await screen.findByRole('button', { name: 'Nueva venta' })
    expect(new Set(sent.map((request) => request.key)).size).toBe(1)
    expect(sent.at(-1)?.body).toEqual(sent[0].body)
  })

  it("a line's rejection is shown next to its item", async () => {
    setup()
    server.use(http.post(INVOICES, () => HttpResponse.json(
      { success: false, message: 'Error de validación', data: 'lines[0].quantity: Existencias insuficientes: disponibles 0' }, { status: 400 })))
    await scanCode(BINDER)
    await findQuantity()
    await payAndCharge()
    expect(await screen.findByText('Existencias insuficientes: disponibles 0')).toBeTruthy()
    expect(getCharge().disabled).toBe(true)
  })

  it("remembers each payment method's account on coming back, and does not ask for a reference with cash", async () => {
    const { sent } = setup()
    await scanCode(BINDER)
    await findQuantity()
    expect(screen.queryByLabelText(/^Referencia/)).toBeNull()
    await pickKnownCustomer()
    await payAndCharge()
    await screen.findByRole('button', { name: 'Nueva venta' })
    cleanup()
    setup()
    await scanField()
    await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Cuenta/).value).toBe(accountIdOf(1, 'GENERAL_CASH')))
    // With another payment method the cash account is not suggested.
    await userEvent.selectOptions(screen.getByLabelText(/^Medio de pago/), 'TRANSFER')
    expect(await screen.findByLabelText(/^Referencia/)).toBeTruthy()
    await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Cuenta/).value).not.toBe(accountIdOf(1, 'GENERAL_CASH')))
    expect(sent[0].body).not.toHaveProperty('paymentReference')
  })

  describe('selling on credit', () => {
    const WITH_DEBTS = [...BILLER, 'RECEIVABLES_READ']
    const balancesHandler = (amount: string) => http.get(apiUrl('/companies/1/receivables/customer-balances'), ({ request }) =>
      ok([{ customerId: new URL(request.url).searchParams.get('customerIds'), outstandingBalance: amount }]))
    const openDialog = async () => {
      await scanCode(BINDER)
      await findQuantity()
      await waitFor(() => expect(getCharge().disabled).toBe(false))
      await userEvent.click(screen.getByRole('button', { name: 'Fiar' }))
      return within(await screen.findByRole('dialog', { name: CREDIT_TITLE }))
    }

    it('to a registered customer: shows what they owed and issues on credit, without payment method or account', async () => {
      const { sent } = setup({ permissions: WITH_DEBTS })
      server.use(balancesHandler('100.00'))
      const dialog = await openDialog()
      const select = dialog.getByLabelText<HTMLSelectElement>(/^Cliente/)
      await waitFor(() => expect(select.options.length).toBeGreaterThan(1))
      const id = select.options[1].value
      await userEvent.selectOptions(select, id)
      const debt = within(dialog.getByLabelText('Deuda'))
      expect(await debt.findByText('RD$ 347.80')).toBeTruthy()
      await userEvent.click(dialog.getByRole('button', { name: 'Confirmar fiado' }))
      expect(await screen.findByText(/^Fiado a /)).toBeTruthy()
      expect(sent[0].body).toMatchObject({ customerId: id, paymentCondition: 'CREDIT', dueDate: addDays(todayIso(), 30), status: 'ISSUED' })
      for (const field of ['paymentMethod', 'paymentAccount', 'paymentReference']) expect(sent[0].body).not.toHaveProperty(field)
    })

    it('without a customer, or to «Consumidor final», it does not sell on credit', async () => {
      const { sent } = setup()
      const dialog = await openDialog()
      await userEvent.click(dialog.getByRole('button', { name: 'Confirmar fiado' }))
      expect(dialog.getByText(NEEDS_NAME)).toBeTruthy()
      await userEvent.click(dialog.getByRole('button', { name: 'Cliente nuevo' }))
      await userEvent.type(dialog.getByLabelText(/^Nombre/), 'consumidor final')
      await userEvent.click(dialog.getByRole('button', { name: 'Confirmar fiado' }))
      expect(dialog.getByText(NEEDS_NAME)).toBeTruthy()
      expect(sent).toHaveLength(0)
    })

    it('registers a new customer; if the name already exists, it does not repeat it', async () => {
      const { sent } = setup()
      const rows: unknown[] = []
      server.use(
        http.post(apiUrl('/companies/1/customers/import'), async ({ request }) => {
          rows.push(...(await request.json() as { rows: unknown[] }).rows)
          return rows.length === 1 ? ok({ newCount: 0, existingRows: [0] }) : ok({ newCount: 1, existingRows: [] })
        }),
        http.get(apiUrl('/companies/1/customers'), ({ request }) => (new URL(request.url).searchParams.get('q') === 'María Peña'
          ? ok({ items: [{ id: WALK_IN, fullName: 'María Peña', taxId: null }], page: 0, size: 100, totalElements: 1, totalPages: 1 }) : undefined)),
      )
      const dialog = await openDialog()
      await userEvent.click(dialog.getByRole('button', { name: 'Cliente nuevo' }))
      await userEvent.type(dialog.getByLabelText(/^Nombre/), 'María Peña')
      await userEvent.type(dialog.getByLabelText(/^Teléfono/), '123')
      await userEvent.click(dialog.getByRole('button', { name: 'Confirmar fiado' }))
      expect(rows).toHaveLength(0)
      await userEvent.clear(dialog.getByLabelText(/^Teléfono/))
      await userEvent.type(dialog.getByLabelText(/^Teléfono/), '8095551234')
      await userEvent.click(dialog.getByRole('button', { name: 'Confirmar fiado' }))
      expect(await dialog.findByText(alreadyRegistered('María Peña'))).toBeTruthy()
      expect(sent).toHaveLength(0)
      await userEvent.click(dialog.getByRole('button', { name: 'Confirmar fiado' }))
      await waitFor(() => expect(sent).toHaveLength(1))
      expect(rows[1]).toEqual({ customerType: 'INDIVIDUAL', fullName: 'María Peña', primaryPhone: '8095551234' })
      expect(sent[0].body).toMatchObject({ customerId: WALK_IN, paymentCondition: 'CREDIT' })
    })

    it('on choosing someone who owes, it says so and leads to collecting from them', async () => {
      vi.stubEnv('VITE_FEATURE_CASH', 'true')
      setup({ permissions: [...WITH_DEBTS, 'PAYMENTS_CREATE'] })
      server.use(balancesHandler('100.00'), http.get(apiUrl('/companies/1/cash-sessions/current'),
        () => HttpResponse.json({ success: false, message: 'No tienes un turno de caja abierto', data: null }, { status: 404 })))
      await scanField()
      await pickKnownCustomer()
      expect((await screen.findByRole('link', { name: 'Cobrar deuda' })).getAttribute('href')).toMatch(/^\/cash\?q=.+/)
    })
  })

  it('the counter clerk gets in, and is warned if they did not open their shift', async () => {
    vi.stubEnv('VITE_FEATURE_CASH', 'true')
    server.use(http.get(apiUrl('/companies/1/cash-sessions/current'),
      () => HttpResponse.json({ success: false, message: 'No tienes un turno de caja abierto', data: null }, { status: 404 })))
    setup({ permissions: ['COMPANY_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'CUSTOMERS_CREATE', 'PRODUCTS_READ', 'PAYMENTS_CREATE', 'RECEIVABLES_READ'] })
    expect(await screen.findByRole('link', { name: 'Abrir turno' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Caja' })).toBeTruthy()
  })

  it('someone who does not invoice does not get in', async () => {
    setup({ permissions: ['INVOICES_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'PAYMENTS_CREATE', 'COMPANY_READ'] })
    expect(await screen.findByText('Sin acceso')).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Punto de venta' })).toBeNull()
  })
})
