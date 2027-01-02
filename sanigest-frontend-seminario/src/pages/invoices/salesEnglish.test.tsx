// @vitest-environment jsdom
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { quotePath, recurringPath } from '@/services/invoices/paths'
import { createCustomersHandlers } from '@/mocks/customers'
import { createInvoicesHandlers } from '@/mocks/invoices'
import { createMovementsHandlers } from '@/mocks/movements'
import { createProductsHandlers } from '@/mocks/products'
import { createQuotesHandlers, mockQuoteId } from '@/mocks/quotes'
import { createRecurringInvoicesHandlers, mockRecurringId } from '@/mocks/recurringInvoices'
import { createSalesHandlers } from '@/mocks/sales'
import { english, leftInSpanish } from '@/test/english'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

/** The sales block in English: no screen leaves its own texts in Spanish, and what is printed is still in Spanish. */

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
  vi.stubEnv('VITE_FEATURE_SALES', 'true')
  localStorage.setItem('sanigest.language', 'en-US')
})

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { cleanup(); server.resetHandlers(); vi.restoreAllMocks() })
afterAll(() => { server.close(); vi.unstubAllEnvs(); localStorage.clear() })

const invoicePath = (index: number) => `/invoices/00000000-0000-4000-c000-0001${String(index).padStart(8, '0')}`

function openScreen(path: string) {
  server.use(
    permissionsHandler({ 1: ['SALES_READ', 'INVOICES_READ', 'INVOICES_CREATE', 'INVOICES_CANCEL', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'COMPANY_READ'] }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    http.get(apiUrl('/companies/1'), () => ok({ id: 1, name: 'Ferretería Central', taxId: '131000009' })),
    http.get(apiUrl('/companies/1/settings'), () => ok(initialCompanySettings(1))),
    ...createQuotesHandlers({ latencyMs: 0 }),
    ...createRecurringInvoicesHandlers({ latencyMs: 0 }),
    ...createInvoicesHandlers({ latencyMs: 0 }),
    ...createSalesHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createProductsHandlers({ latencyMs: 0 }),
    ...createMovementsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })} /></Provider>)
}

it.each([
  ['/invoices?page=1', 'Invoicing', 'FAC-000001'],
  ['/invoices/new', 'Invoicing', 'New invoice'],
  [invoicePath(3), 'Invoicing', 'Credit note'],
  ['/invoices/quotes', 'Quotes', 'COT-000001'],
  ['/invoices/quotes/new', 'Quotes', 'New quote'],
  [quotePath(mockQuoteId(1, 1)), 'Quotes', 'Quote total'],
  ['/invoices/recurring', 'Recurring invoices', 'Frequency'],
  ['/invoices/recurring/new', 'Recurring invoices', 'New recurring invoice'],
  [recurringPath(mockRecurringId(1, 1)), 'Recurring invoices', 'Total of each invoice'],
  ['/sales', 'Sales', 'Average sale'],
  ['/pos', 'Point of sale', 'Barcode, SKU or name'],
])('%s is in English', async (path, title, text) => {
  openScreen(path)
  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  await within(screen.getByRole('main')).findAllByText(text)
  expect(leftInSpanish()).toEqual([])
})

it("the quote is printed in the company's language, header included", async () => {
  openScreen(quotePath(mockQuoteId(1, 1)))
  // The header only renders once the company has loaded, after the rest of the page.
  const issuer = await screen.findByRole('group', { name: 'Emisor' })
  const totalsText = () => screen.getByRole('main').querySelector('dl:last-of-type')?.textContent
  expect(within(issuer).getByText('Quote')).toBeTruthy()
  expect(totalsText()).toContain('Quote total')
  expect(leftInSpanish()).toEqual([])

  window.dispatchEvent(new Event('beforeprint'))
  expect(within(issuer).getByText('Cotización')).toBeTruthy()
  expect(totalsText()).toContain('Total de la cotización')
  window.dispatchEvent(new Event('afterprint'))
})

it('the invoice is shown in English and printed in Spanish', async () => {
  openScreen(invoicePath(3))
  await screen.findByText('Invoice total')
  const labelTexts = () => [...screen.getByRole('main').querySelectorAll('dt, th')].map((element) => element.textContent)
  const onScreen = labelTexts()
  expect(onScreen).toContain('Payment terms')
  expect(screen.getByText('Partial')).toBeTruthy()

  vi.spyOn(window, 'print').mockImplementation(() => {
    window.dispatchEvent(new Event('beforeprint'))
    // What the browser captures: it is already in Spanish, without waiting for another cycle.
    expect(labelTexts()).toEqual(expect.arrayContaining(['Tipo de comprobante', 'Condición de pago', 'Producto o servicio', 'Total de la factura']))
    expect(labelTexts().filter((label) => english.has(label ?? ''))).toEqual([])
    expect(screen.getByText('Parcial')).toBeTruthy()
    window.dispatchEvent(new Event('afterprint'))
  })
  await userEvent.click(screen.getByRole('button', { name: 'Print' }))
  expect(window.print).toHaveBeenCalledOnce()
  await waitFor(() => expect(labelTexts()).toEqual(onScreen))
})

it('the receipt comes out in Spanish in the preview too, with the dialog in English', async () => {
  openScreen(invoicePath(3))
  await userEvent.click(await screen.findByRole('button', { name: 'Print receipt' }))
  const dialog = screen.getByRole('dialog', { name: 'Receipt' })
  expect(within(dialog).getByLabelText('Paper width')).toBeTruthy()
  const receipt = within(dialog).getByRole('article', { name: 'Recibo' })
  expect(receipt.textContent).toContain('Factura de Consumo')
  expect(receipt.textContent).toContain('PagoCrédito')
  act(() => window.dispatchEvent(new Event('afterprint')))
})
