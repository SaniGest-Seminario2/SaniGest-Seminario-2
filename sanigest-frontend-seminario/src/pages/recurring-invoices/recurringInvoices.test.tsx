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
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createRecurringInvoicesHandlers, mockRecurringId, resetRecurringInvoicesMock } from '@/mocks/recurringInvoices'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { END_BEFORE_NEXT } from '@/services/recurring-invoices/recurringInvoiceForm'
import { recurringPath } from '@/services/invoices/paths'
import { STATUS_NOTES } from '@/types/recurringInvoices'
import { CHANGED } from '@/constants/recurringInvoices'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetRecurringInvoicesMock()
  resetInvoicesMock()
  resetCustomersMock()
  resetProductsMock()
  resetMovementsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const BILLER = ['SALES_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ']
const FINISHED = recurringPath(mockRecurringId(1, 0))
const ACTIVE = recurringPath(mockRecurringId(1, 2))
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
    http.post(apiUrl('/companies/1/recurring-invoices'), async ({ request }) => {
      bodies.push(await request.clone().json() as Record<string, unknown>)
    }),
    ...createRecurringInvoicesHandlers({ latencyMs: 0 }),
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
  await user.click(await screen.findByRole('link', { name: 'Recurrentes' }))
  const row = (await screen.findByRole('cell', { name: 'Sarai Rodríguez' })).closest('tr') as HTMLElement
  expect(within(row).getByText('Mensual')).toBeTruthy()
  expect(within(row).getByText('Activa')).toBeTruthy()
  await user.selectOptions(getField('Estado'), 'En pausa')
  await waitFor(() => expect(screen.queryByRole('cell', { name: 'Sarai Rodríguez' })).toBeNull())
  expect(await screen.findByRole('cell', { name: 'Farmacia 2' })).toBeTruthy()
})

it('creates a cash one, with an end date and the catalog price', async () => {
  const { bodies, user } = setup('/invoices/recurring/new')
  await waitForOption(await screen.findByLabelText(/^Cliente/), CUSTOMER_2)
  await user.selectOptions(getField(/^Cliente/), CUSTOMER_2)
  await user.selectOptions(getField(/^Frecuencia/), 'Trimestral')
  await user.selectOptions(getField(/^Condición de pago/), 'Contado')
  expect(screen.queryByLabelText(/^Días para pagar/)).toBeNull()
  await user.selectOptions(getField(/^Tipo de ingreso/), 'Ingresos por arrendamientos')
  await waitForOption(getField(/^Producto o servicio/), PRODUCT_0)
  await user.selectOptions(getField(/^Producto o servicio/), PRODUCT_0)
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('18,500.00'))

  await user.type(getField(/^Fecha de fin/), addDays(todayIso(), -1))
  await user.click(getButton('Guardar'))
  expect(await screen.findByText(END_BEFORE_NEXT)).toBeTruthy()
  expect(bodies).toHaveLength(0)

  await user.clear(getField(/^Fecha de fin/))
  await user.type(getField(/^Fecha de fin/), addDays(todayIso(), 200))
  await user.click(getButton('Guardar'))
  expect(await screen.findByText('Factura recurrente guardada')).toBeTruthy()
  expect(await screen.findByRole('heading', { name: 'Ángel Manuel Francis Santana' })).toBeTruthy()
  expect(screen.getByText('Ingresos por arrendamientos')).toBeTruthy()
  expect(bodies[0]).toMatchObject({
    incomeType: 'RENTAL',
    customerId: CUSTOMER_2, frequency: 'QUARTERLY', nextDate: todayIso(), endDate: addDays(todayIso(), 200), creditDays: 0,
    lines: [{ productId: PRODUCT_0, quantity: '1' }],
  })
})

it("the draft it created keeps its price even if the catalog's goes up, and links to it", async () => {
  const { router, user } = setup(ACTIVE)
  await user.click(await screen.findByRole('link', { name: 'FAC-000013' }))
  expect(await screen.findByRole('link', { name: 'Factura recurrente' })).toBeTruthy()
  const product = await (await fetch(apiUrl(`/companies/1/products/${PRODUCT_0}`), { headers: { Authorization: 'Bearer t' } })).json() as { data: object }
  server.use(http.get(apiUrl(`/companies/1/products/${PRODUCT_0}`), () => ok({ ...product.data, price: '20000.00' })))
  await user.click(screen.getByRole('link', { name: 'Editar' }))
  expect(await screen.findByText(/Precio de la factura recurrente/)).toBeTruthy()
  await waitFor(() => expect(getField(/^Precio unitario/).value).toContain('18,500.00'))
  await user.click(getButton('Guardar borrador'))
  expect(await screen.findByText('Factura guardada')).toBeTruthy()
  await user.click(await screen.findByRole('link', { name: 'Factura recurrente' }))
  expect(router.state.location.pathname).toBe(ACTIVE)
})

it('is paused and resumed', async () => {
  const { user } = setup(ACTIVE)
  await user.click(await screen.findByRole('button', { name: 'Pausar' }))
  expect(await screen.findByText(STATUS_NOTES.PAUSED)).toBeTruthy()
  await user.click(getButton('Reanudar'))
  expect(await screen.findByText(STATUS_NOTES.ACTIVE)).toBeTruthy()
})

it('a finished one asks for another date on editing and becomes active again', async () => {
  const { user } = setup(FINISHED)
  expect(await screen.findByText(STATUS_NOTES.FINISHED)).toBeTruthy()
  await user.click(screen.getByRole('link', { name: 'Editar' }))
  expect((await screen.findByLabelText(/^Próxima factura/) as HTMLInputElement).value).toBe('')
  await user.type(getField(/^Próxima factura/), todayIso())
  await user.clear(getField(/^Fecha de fin/))
  await user.click(getButton('Guardar'))
  expect(await screen.findByText(STATUS_NOTES.ACTIVE)).toBeTruthy()
})

it('if another user changed it, it warns', async () => {
  const { user } = setup(ACTIVE)
  await screen.findByRole('button', { name: 'Pausar' })
  server.use(http.put(apiUrl(`/companies/1/recurring-invoices/${mockRecurringId(1, 2)}/status`), () => fail(409, 'Conflicto')))
  await user.click(getButton('Pausar'))
  expect(await screen.findByText(CHANGED)).toBeTruthy()
})

it('someone who only reads invoices views it, but does not change it', async () => {
  setup(ACTIVE, ['INVOICES_READ', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ'])
  expect(await screen.findByRole('heading', { name: 'Sarai Rodríguez' })).toBeTruthy()
  expect(screen.queryByRole('button', { name: 'Pausar' })).toBeNull()
  expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
})
