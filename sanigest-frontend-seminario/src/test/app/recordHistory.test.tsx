// @vitest-environment jsdom
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { createMovementsHandlers, resetMovementsMock } from '@/mocks/movements'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createPurchasesHandlers, resetPurchasesMock } from '@/mocks/purchases'
import { createQuotesHandlers, mockQuoteId, resetQuotesMock } from '@/mocks/quotes'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { makeStore } from '@/store/store'
import { routes } from '@/test/routes'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

/** The "Historial" tab of the records, on the real routes, and who can open the log. */

vi.hoisted(() => {
  for (const flag of ['INVOICES', 'PRODUCTS', 'PURCHASES', 'SUPPLIERS', 'CUSTOMERS']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
})
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  cleanup()
  server.resetHandlers()
  for (const reset of [resetCustomersMock, resetInvoicesMock, resetMovementsMock, resetProductsMock, resetPurchasesMock, resetQuotesMock, resetSuppliersMock]) reset()
})
afterAll(() => { server.close(); vi.unstubAllEnvs() })

const READ = ['COMPANY_READ', 'INVOICES_READ', 'SALES_READ', 'CUSTOMERS_READ', 'SUPPLIERS_READ', 'PRODUCTS_READ', 'INVENTORY_READ', 'PURCHASES_READ', 'EXPENSES_READ']
const mockId = (series: string, index: number) => `00000000-0000-4000-${series}-0001${String(index).padStart(8, '0')}`

const RECORDS = [
  ['/invoices', 'SALES_INVOICE', mockId('c000', 10)],
  ['/invoices/quotes', 'QUOTE', mockQuoteId(1, 2)],
  ['/purchases', 'PURCHASE', mockId('b000', 10)],
  ['/products', 'PRODUCT', mockId('a000', 3)],
  ['/customers', 'CUSTOMER', mockId('9000', 0)],
  ['/suppliers', 'SUPPLIER', mockId('8000', 0)],
] as const

function setup(path: string, permissions: string[]) {
  const queries: Record<string, string>[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.get(apiUrl('/companies/1/audit'), ({ request }) => {
      const query = Object.fromEntries(new URL(request.url).searchParams)
      queries.push(query)
      const entry = {
        id: 'e1', occurredAt: '2026-12-23T15:04:00Z', actorUserId: 'u1', actorName: 'Ana Pérez', action: 'UPDATED', documentType: query.documentType,
        documentId: query.documentId, documentNumber: 'X-1', targetUserId: null, targetName: null, reason: null, omittedChanges: 0,
        changes: [{ field: 'total', before: '50000.00', after: '45000.00' }],
      }
      return ok({ items: [entry], page: 0, size: 20, totalElements: 1, totalPages: 1 })
    }),
    ...createInvoicesHandlers({ latencyMs: 0 }), ...createQuotesHandlers({ latencyMs: 0 }), ...createPurchasesHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }), ...createCustomersHandlers({ latencyMs: 0 }), ...createSuppliersHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, queries }
}

/** The tabs are links or buttons, depending on the record. */
const findHistoryTab = () => screen.queryByRole('tab', { name: 'Historial' }) ?? screen.queryByRole('button', { name: 'Historial' })

describe.each(RECORDS)('%s', (list, documentType, id) => {
  it('the history says who changed it, when, and from what to what', async () => {
    const { router, queries } = setup(`${list}/${id}`, [...READ, 'AUDIT_READ'])
    await vi.waitFor(() => expect(findHistoryTab()).not.toBeNull())
    expect(queries).toEqual([])
    await userEvent.click(findHistoryTab() as HTMLElement)
    const table = await screen.findByRole('table', { name: 'Historial' })
    const row = (await within(table).findByText('Ana Pérez')).closest('tr') as HTMLElement
    expect(row.textContent).toContain('23/12/2026 11:04')
    expect(row.textContent).toContain('Total: RD$ 50,000.00 → RD$ 45,000.00')
    expect(queries).toEqual([{ documentType, documentId: id, page: '0', size: '10' }])
    expect(router.state.location.search).toBe('?tab=audit')
  })

  it('whoever cannot read the log has no such tab, not even by its URL', async () => {
    const { queries } = setup(`${list}/${id}?tab=audit`, READ)
    await screen.findByRole('heading', { level: 2 })
    expect(findHistoryTab()).toBeNull()
    expect(queries).toEqual([])
  })
})

it('a cashier cannot open the audit log of the company', async () => {
  const { queries } = setup('/team/audit', ['COMPANY_READ', 'INVOICES_READ'])
  expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  expect(screen.queryByRole('tab', { name: 'Auditoría' })).toBeNull()
  expect(queries).toEqual([])
})
