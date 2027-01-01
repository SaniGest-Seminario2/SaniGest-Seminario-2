// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createPurchasesHandlers, resetPurchasesMock } from '@/mocks/purchases'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { recordListPath } from '@/shared/lib/recordNavigation'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { receivedToForm } from '@/services/purchases/toPurchaseForm'
import type { ReceivedInvoice } from '@/types/receivedInvoices'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  for (const flag of ['PURCHASES', 'SUPPLIERS', 'PRODUCTS']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetPurchasesMock()
  resetProductsMock()
  resetSuppliersMock()
  resetMovementsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PURCHASES_READ', 'DGII_MODULES', 'PURCHASES_CREATE', 'EXPENSES_READ', 'EXPENSES_CREATE', 'SUPPLIERS_READ', 'SUPPLIERS_CREATE', 'PRODUCTS_READ']
const URL = apiUrl('/companies/1/received-invoices')
const INVOICE: ReceivedInvoice = {
  id: 'r1', issuerTaxId: '131000002', issuerName: 'Papelera del Sol SRL', ncf: 'E310000000042', issueDate: '2026-12-20',
  paymentCondition: 'CREDIT', dueDate: '2027-01-19', subtotal: '4875.00', discount: '172.50', itbis: '846.45', total: '5548.95',
  taxes: { selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '0.00' }, receivedAt: '2026-12-20T15:00:00Z', status: 'PENDING', reason: null, respondedBy: null, respondedAt: null, responseSent: false,
  supplierId: null, purchase: null,
  lines: [
    { description: 'Resma de papel', quantity: '5', unitPrice: '285.00', discountPercent: '0.00', itbisRate: '18.00', total: '1681.50' },
    { description: 'Tóner negro', quantity: '1', unitPrice: '3450.00', discountPercent: '5.00', itbisRate: '18.00', total: '3867.45' },
  ],
}

async function firstSupplierId(): Promise<string> {
  const response = await fetch(apiUrl('/companies/1/suppliers'), { headers: { Authorization: 'Bearer t' } })
  return ((await response.json()) as { data: { items: { id: string }[] } }).data.items[0].id
}

function setup(path: string, { invoice = INVOICE, permissions = ALL, simulated = true } = {}) {
  let current = invoice
  const sent: unknown[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.get(URL, () => ok({
      items: [{ ...current, lines: [] }], page: 0, size: 20, totalElements: 1, totalPages: 1, available: simulated, simulated,
    })),
    http.post(`${URL}/simulation`, async ({ request }) => {
      sent.push(await request.json())
      return ok(current)
    }),
    http.get(`${URL}/r1`, () => ok(current)),
    http.post(`${URL}/r1/response`, async ({ request }) => {
      const body = await request.json() as { decision: 'APPROVED' | 'REJECTED'; reason?: string }
      sent.push(body)
      if (current.status !== 'PENDING') return fail(409, 'Conflicto')
      current = {
        ...current, status: body.decision, reason: body.reason ?? null, respondedBy: 'Ana Pérez', respondedAt: '2026-12-21T15:00:00Z',
        responseSent: true,
      }
      return ok(current)
    }),
    http.post(apiUrl('/companies/1/purchases'), async ({ request }) => { sent.push(await request.clone().json()) }),
    ...createPurchasesHandlers({ latencyMs: 0 }), ...createSuppliersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }), ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, sent }
}
const clickButton = async (role: 'button' | 'link', name: string | RegExp) => userEvent.click(await screen.findByRole(role, { name }))

describe('received invoices', () => {
  it('lists with the issuer and without a purchase, and simulates the arrival of another', async () => {
    const { sent } = setup('/purchases/received')
    const row = within((await screen.findByText('E310000000042')).closest('tr') as HTMLElement)
    expect(row.getByText('131-00000-2')).toBeTruthy()
    expect(row.getByText('Por responder')).toBeTruthy()
    expect(row.getByText('Sin registrar')).toBeTruthy()
    await clickButton('button', 'Recibir factura de prueba')
    await userEvent.selectOptions(within(screen.getByRole('dialog')).getByLabelText('Qué factura'), 'Restaurante, con propina legal')
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Recibir factura' }))
    expect(await screen.findByText('Llegó la factura E310000000042')).toBeTruthy()
    expect(sent).toEqual([{ kind: 'RESTAURANT' }])
  })

  it('without the simulator or the creation permission, it is view-only', async () => {
    setup('/purchases/received/r1', { permissions: ['PURCHASES_READ', 'DGII_MODULES'], simulated: false })
    expect(await screen.findByRole('heading', { name: /E310000000042/ })).toBeTruthy()
    for (const name of ['Aprobar', 'Rechazar']) expect(screen.queryByRole('button', { name })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Registrar proveedor' })).toBeNull()
  })

  it('reading expenses is not enough', async () => {
    setup('/purchases/received', { permissions: ['EXPENSES_READ'] })
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
  })

  it('approves once confirmed', async () => {
    const { sent } = setup('/purchases/received/r1')
    await clickButton('button', 'Aprobar')
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Aprobar' }))
    expect(await screen.findByText('Respuesta comunicada al proveedor y a la DGII.')).toBeTruthy()
    expect(sent).toEqual([{ decision: 'APPROVED' }])
    expect(screen.queryByRole('button', { name: 'Rechazar' })).toBeNull()
  })

  it('rejects only with a reason and no longer allows registering the purchase', async () => {
    const { sent } = setup('/purchases/received/r1', { invoice: { ...INVOICE, supplierId: 's1' } })
    expect(await screen.findByRole('link', { name: 'Registrar compra' })).toBeTruthy()
    await clickButton('button', 'Rechazar')
    const dialog = within(screen.getByRole('dialog'))
    expect((dialog.getByRole('button', { name: 'Rechazar' }) as HTMLButtonElement).disabled).toBe(true)
    await userEvent.type(dialog.getByLabelText(/Motivo/), 'No es nuestra')
    await userEvent.click(dialog.getByRole('button', { name: 'Rechazar' }))
    expect(await screen.findByText('No es nuestra')).toBeTruthy()
    expect(sent).toEqual([{ decision: 'REJECTED', reason: 'No es nuestra' }])
    expect(screen.queryByRole('link', { name: 'Registrar compra' })).toBeNull()
  })

  it('an unregistered issuer leads to the supplier creation form with its data and comes back', async () => {
    const { router } = setup('/purchases/received/r1')
    await clickButton('link', 'Registrar proveedor')
    expect((await screen.findByLabelText(/Nombre comercial/) as HTMLInputElement).value).toBe('Papelera del Sol SRL')
    expect((screen.getByLabelText(/RNC/) as HTMLInputElement).value).toBe('131-00000-2')
    await userEvent.selectOptions(screen.getByLabelText(/Categoría principal/), 'OTHER')
    await clickButton('button', 'Guardar proveedor')
    await clickButton('link', 'Volver a la factura')
    await waitFor(() => expect(router.state.location.pathname).toBe('/purchases/received/r1'))
  })

  it("registers an expense with the invoice's data", async () => {
    setup('/purchases')
    const supplierId = await firstSupplierId()
    document.body.innerHTML = ''
    const { router, sent } = setup('/purchases/new?received=r1', { invoice: { ...INVOICE, supplierId } })
    const ncf = await screen.findByLabelText(/NCF o e-NCF/) as HTMLInputElement
    expect(ncf.value).toBe('E310000000042')
    expect(ncf.readOnly).toBe(true)
    // Purchase: each line says what the invoice carries and the product is still to be chosen.
    expect(screen.getByText('En la factura: Resma de papel')).toBeTruthy()
    expect((screen.getAllByLabelText(/Costo unitario/)[1] as HTMLInputElement).value).toBe('3,450.00')

    await userEvent.selectOptions(screen.getByLabelText(/Tipo de operación/), 'EXPENSE')
    expect((screen.getByLabelText(/Concepto/) as HTMLInputElement).value).toBe('Resma de papel, Tóner negro')
    expect(screen.queryByText(/La factura del proveedor suma/)).toBeNull()
    await clickButton('button', 'Registrar operación')
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Registrar operación' }))
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/purchases\/[^/]+$/))
    expect(sent[0]).toMatchObject({
      type: 'EXPENSE', supplierId, ncf: 'E310000000042', receiptType: 'CREDITO_FISCAL', paymentCondition: 'CREDIT', dueDate: '2027-01-19',
      documentDate: '2026-12-20', status: 'REGISTERED', expense: { amount: '4702.50', itbisRate: '18.00' },
    })
  })

  it('the tip, the excise tax and the other taxes are shown and arrive filled in to the purchase', async () => {
    setup('/purchases')
    const supplierId = await firstSupplierId()
    document.body.innerHTML = ''
    const invoice: ReceivedInvoice = {
      ...INVOICE, supplierId, subtotal: '7350.00', discount: '0.00', itbis: '1323.00', total: '9565.00',
      taxes: { selectiveTax: '735.00', otherTaxes: '147.00', legalTip: '10.00' },
      lines: [{ description: 'Internet', quantity: '1', unitPrice: '7350.00', discountPercent: '0.00', itbisRate: '18.00', total: '8673.00' }],
    }
    const { router, sent } = setup('/purchases/received/r1', { invoice })
    const totals = within(await screen.findByLabelText('Totales'))
    expect(totals.getAllByRole('definition').map((element) => element.textContent))
      .toEqual(['RD$ 7,350.00', 'RD$ 0.00', 'RD$ 1,323.00', 'RD$ 735.00', 'RD$ 147.00', 'RD$ 10.00', 'RD$ 9,565.00'])
    await clickButton('link', 'Registrar compra')
    await userEvent.selectOptions(await screen.findByLabelText(/Tipo de operación/), 'EXPENSE')
    expect((screen.getByLabelText(/^Impuesto selectivo/) as HTMLInputElement).value).toBe('735.00')
    expect(screen.queryByText(/La factura del proveedor suma/)).toBeNull()
    await clickButton('button', 'Registrar operación')
    await userEvent.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Registrar operación' }))
    await waitFor(() => expect(router.state.location.pathname).toMatch(/^\/purchases\/(?!new)[^/]+$/))
    expect(sent[0]).toMatchObject({ taxes: { selectiveTax: '735.00', otherTaxes: '147.00', legalTip: '10.00', itbisToCost: '0.00' } })
  })

  it('one that already has a purchase is not registered again', async () => {
    setup('/purchases/new?received=r1', { invoice: { ...INVOICE, supplierId: 's1', purchase: { id: 'p1', number: 'CMP-000009' } } })
    expect(await screen.findByText('Esta factura ya está registrada como CMP-000009.')).toBeTruthy()
    expect(screen.queryByLabelText(/NCF o e-NCF/)).toBeNull()
  })
})

it("with different rates the expense uses the company's one and the user adjusts", () => {
  const mixed = { ...INVOICE, lines: [INVOICE.lines[0], { ...INVOICE.lines[1], itbisRate: '16.00' }] }
  expect(receivedToForm(mixed, 'EXPENSE', '18.00').expense.itbisRate).toBe('18.00')
  expect(receivedToForm(mixed, 'ASSET', '18.00').lines[1]).toMatchObject({ description: 'Tóner negro', itbisRate: '16.00' })
})

it('on switching company, the detail page goes back to its list', () => {
  expect(recordListPath('/purchases/received/r1')).toBe('/purchases/received')
  expect(recordListPath('/purchases/received')).toBeNull()
  expect(recordListPath('/purchases/p1/edit')).toBe('/purchases')
})
