// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock, setMockUnits } from '@/mocks/products'
import { createQuotesHandlers, mockQuoteId, resetQuotesMock } from '@/mocks/quotes'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { NOT_EDITABLE, CHANGED, EXPIRED_NOTE } from '@/constants/quotes'
import { DEFAULT_VALIDITY_DAYS, PAST_DATE } from '@/services/quotes/quoteForm'
import { quotePath } from '@/services/invoices/paths'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetQuotesMock()
  resetInvoicesMock()
  resetCustomersMock()
  resetProductsMock()
  resetMovementsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const BILLER = ['SALES_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
const EXPIRED = quotePath(mockQuoteId(1, 0))
const REJECTED = quotePath(mockQuoteId(1, 1))
const OPEN = quotePath(mockQuoteId(1, 2))
const PRODUCT_0 = '00000000-0000-4000-a000-000100000000'
// On the first page of the customer selector (alphabetical order).
const CUSTOMER_2 = '00000000-0000-4000-9000-000100000002'

function setup(entry: string, permissions = BILLER) {
  const bodies: Record<string, unknown>[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'BILLER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/quotes'), async ({ request }) => {
      bodies.push(await request.clone().json() as Record<string, unknown>)
    }),
    ...createQuotesHandlers({ latencyMs: 0 }),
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
  return { router, bodies, user: userEvent.setup() }
}

const getField = (label: RegExp | string) => screen.getByLabelText(label) as HTMLInputElement
const waitForOption = (element: HTMLElement, value: string) =>
  waitFor(() => expect([...(element as HTMLSelectElement).options].some((option) => option.value === value)).toBe(true))
const getButton = (name: string) => screen.getByRole('button', { name })

it('reached from Facturación; the list shows and filters by status', async () => {
  const { user } = setup('/invoices')
  await user.click(await screen.findByRole('link', { name: 'Cotizaciones' }))
  const row = (await screen.findByRole('cell', { name: 'COT-000001' })).closest('tr') as HTMLElement
  expect(within(row).getByText('Vencida')).toBeTruthy()
  await user.selectOptions(getField('Estado'), 'Vigente')
  await waitFor(() => expect(screen.queryByRole('cell', { name: 'COT-000001' })).toBeNull())
  expect(await screen.findByRole('cell', { name: 'COT-000003' })).toBeTruthy()
})

it('creates a quote with the catalog price and a proposed validity', async () => {
  const { router, bodies, user } = setup('/invoices/quotes/new')
  await waitForOption(await screen.findByLabelText(/^Cliente/), CUSTOMER_2)
  expect(getField(/^Válida hasta/).value).toBe(addDays(todayIso(), DEFAULT_VALIDITY_DAYS))
  await user.selectOptions(getField(/^Cliente/), CUSTOMER_2)
  await waitForOption(getField(/^Producto o servicio/), PRODUCT_0)
  await user.selectOptions(getField(/^Producto o servicio/), PRODUCT_0)
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('18,500.00'))

  await user.clear(getField(/^Válida hasta/))
  await user.type(getField(/^Válida hasta/), addDays(todayIso(), -1))
  await user.click(getButton('Guardar cotización'))
  expect(await screen.findByText(PAST_DATE)).toBeTruthy()
  expect(bodies).toHaveLength(0)

  await user.clear(getField(/^Válida hasta/))
  await user.type(getField(/^Válida hasta/), todayIso())
  await user.click(getButton('Guardar cotización'))
  expect(await screen.findByText('Cotización guardada')).toBeTruthy()
  expect(await screen.findByRole('heading', { name: 'COT-000004 · Ángel Manuel Francis Santana' })).toBeTruthy()
  expect(bodies[0]).toMatchObject({ customerId: CUSTOMER_2, validUntil: todayIso(), lines: [{ productId: PRODUCT_0, quantity: '1' }] })
  expect(router.state.location.pathname).toMatch(/^\/invoices\/quotes\//)
})

it('a price set by hand goes on to the draft, where whoever cannot set it only keeps it', async () => {
  const { bodies, user } = setup('/invoices/quotes/new', [...BILLER, 'PRICES_OVERRIDE'])
  await waitForOption(await screen.findByLabelText(/^Cliente/), CUSTOMER_2)
  await user.selectOptions(getField(/^Cliente/), CUSTOMER_2)
  await waitForOption(getField(/^Producto o servicio/), PRODUCT_0)
  await user.selectOptions(getField(/^Producto o servicio/), PRODUCT_0)
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('18,500.00'))
  await user.clear(getField(/^Precio unitario/))
  await user.type(getField(/^Precio unitario/), '17000')
  await user.click(getButton('Guardar cotización'))
  expect(await screen.findByText('Cambiado a mano; era RD$ 18,500.00')).toBeTruthy()
  expect(bodies[0]).toMatchObject({ lines: [{ unitPrice: '17000.00', manualPrice: true }] })

  server.use(permissionsHandler({ 1: BILLER }))
  await user.click(getButton('Convertir en factura'))
  await user.click(getButton('Crear borrador'))
  expect(await screen.findByText('Precio cambiado a mano. El normal es RD$ 18,500.00.')).toBeTruthy()
  expect(getField(/^Precio unitario/).value).toContain('17,000.00')
  await user.click(getButton('Guardar borrador'))
  expect(await screen.findByText('Cambiado a mano; era RD$ 18,500.00')).toBeTruthy()
})

it("is converted into a draft that keeps the quoted price even if the catalog's goes up", async () => {
  const { router, user } = setup(OPEN)
  await user.click(await screen.findByRole('button', { name: 'Convertir en factura' }))
  const product = await (await fetch(apiUrl(`/companies/1/products/${PRODUCT_0}`), { headers: { Authorization: 'Bearer t' } })).json() as { data: object }
  server.use(http.get(apiUrl(`/companies/1/products/${PRODUCT_0}`), () => ok({ ...product.data, price: '20000.00' })))
  await user.click(getButton('Crear borrador'))

  expect(await screen.findByRole('heading', { name: 'Editar factura' })).toBeTruthy()
  expect(router.state.location.pathname).toMatch(/^\/invoices\/[^/]+\/edit$/)
  expect(await screen.findByText(/Precio cotizado en COT-000003/)).toBeTruthy()
  // With the product's record already read (it shows its rate), the price is still the quoted one.
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('18,500.00'))

  await user.click(getButton('Guardar borrador'))
  await user.click(await screen.findByRole('link', { name: 'COT-000003' }))
  expect(await screen.findByText('Facturada')).toBeTruthy()
  expect(screen.getByRole('link', { name: 'FAC-000013' })).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Convertir en factura' })).toBeNull()
})

it('an expired one is not invoiced: on editing it another validity is proposed and it is valid again', async () => {
  const { user } = setup(EXPIRED)
  expect(await screen.findByText(EXPIRED_NOTE)).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Convertir en factura' })).toBeNull()
  await user.click(screen.getByRole('link', { name: 'Editar' }))
  expect((await screen.findByLabelText(/^Válida hasta/) as HTMLInputElement).value).toBe(addDays(todayIso(), DEFAULT_VALIDITY_DAYS))
  await user.click(getButton('Guardar cotización'))
  expect(await screen.findByText('Vigente')).toBeTruthy()
  expect(getButton('Convertir en factura')).toBeTruthy()
})

it('is rejected and reopened; a rejected one is not edited', async () => {
  const { user } = setup(OPEN)
  await user.click(await screen.findByRole('button', { name: 'Marcar como rechazada' }))
  await user.click(await screen.findByRole('button', { name: 'Reabrir' }))
  expect(await screen.findByRole('button', { name: 'Convertir en factura' })).toBeTruthy()

  cleanup()
  setup(`${REJECTED}/edit`)
  expect(await screen.findByText(NOT_EDITABLE)).toBeTruthy()
})

it('if another user changed it, it warns', async () => {
  const { user } = setup(OPEN)
  await screen.findByRole('button', { name: 'Convertir en factura' })
  server.use(http.post(apiUrl(`/companies/1/quotes/${mockQuoteId(1, 2)}/invoice`), () => fail(409, 'Conflicto')))
  await user.click(getButton('Convertir en factura'))
  await user.click(getButton('Crear borrador'))
  expect(await screen.findByText(CHANGED)).toBeTruthy()
})

it('someone who only reads invoices views and prints, but does not write', async () => {
  setup(OPEN, ['INVOICES_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ'])
  expect(await screen.findByRole('button', { name: 'Imprimir' })).toBeTruthy()
  for (const name of ['Convertir en factura', 'Marcar como rechazada']) expect(screen.queryByRole('button', { name })).toBeNull()
  expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
})

it('quotes by the box, and the draft of the invoice keeps the unit and its price', async () => {
  const binder = '00000000-0000-4000-a000-000100000006'
  setMockUnits(1, binder, [{ unit: 'BOX', factor: '10', forSale: true, forPurchase: true }])
  const { bodies, user } = setup('/invoices/quotes/new')
  await waitForOption(await screen.findByLabelText(/^Cliente/), CUSTOMER_2)
  await user.selectOptions(getField(/^Cliente/), CUSTOMER_2)
  await waitForOption(getField(/^Producto o servicio/), binder)
  await user.selectOptions(getField(/^Producto o servicio/), binder)
  const unit = await screen.findByLabelText(/^Unidad$/)
  expect([...(unit as HTMLSelectElement).options].map((option) => option.text)).toEqual(['Unidad', 'Caja de 10'])
  await user.selectOptions(unit, 'BOX')
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('2,100.00'))
  // 40 in stock.
  expect(screen.getByText('Disponible: 4')).toBeTruthy()
  await user.click(getButton('Guardar cotización'))
  expect(await screen.findByRole('cell', { name: 'Caja de 10' })).toBeTruthy()
  expect(bodies[0].lines).toMatchObject([{ productId: binder, unit: 'BOX', quantity: '1', unitPrice: '2100.00' }])

  await user.click(getButton('Convertir en factura'))
  await user.click(getButton('Crear borrador'))
  await screen.findByRole('heading', { name: 'Editar factura' })
  expect(((await screen.findByLabelText(/^Unidad$/)) as HTMLSelectElement).value).toBe('BOX')
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('2,100.00'))
  await user.selectOptions(getField(/^Unidad$/), '')
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('210.00'))
})
