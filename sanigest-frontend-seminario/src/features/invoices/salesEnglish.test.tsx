// @vitest-environment jsdom
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { initialCompanySettings } from '@/features/company-settings/support/companySettingsBackend'
import { companySelected } from '@/features/company/activeCompanySlice'
import { quotePath } from '@/features/quotes/model/types'
import { recurringPath } from '@/features/recurring-invoices/model/types'
import { createCustomersHandlers } from '@/mocks/customers'
import { createInvoicesHandlers } from '@/mocks/invoices'
import { createMovementsHandlers } from '@/mocks/movements'
import { createProductsHandlers } from '@/mocks/products'
import { createQuotesHandlers, mockQuoteId } from '@/mocks/quotes'
import { createRecurringInvoicesHandlers, mockRecurringId } from '@/mocks/recurringInvoices'
import { createSalesHandlers } from '@/mocks/sales'
import { resources } from '@/shared/i18n'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

/** El bloque de ventas en inglés: ninguna pantalla deja textos suyos en español, y lo impreso sigue en español. */

// El idioma se fija al cargar los módulos: se elige antes de los `import`.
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

function open(path: string) {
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

const english = new Set(Object.values(resources.en).flatMap((ns) => Object.values(ns) as string[]))
/** `Consumidor final` es también el nombre de un cliente. */
const spanish = new Set(Object.values(resources.es).flatMap((ns) => Object.values(ns) as string[])
  .filter((text) => !english.has(text) && !text.includes('{{') && text !== 'Consumidor final'))

/** Textos y etiquetas de la pantalla que son, tal cual, los del español. Lo impreso (`Emisor`) no se ve. */
function leftInSpanish(): string[] {
  const main = screen.getByRole('main')
  const texts: string[] = []
  const walker = document.createTreeWalker(main, NodeFilter.SHOW_TEXT)
  while (walker.nextNode()) texts.push(walker.currentNode.textContent ?? '')
  main.querySelectorAll('[aria-label], [placeholder], [title]').forEach((el) =>
    ['aria-label', 'placeholder', 'title'].forEach((name) => texts.push(el.getAttribute(name) ?? '')))
  return texts.map((text) => text.trim()).filter((text) => spanish.has(text))
}

it.each([
  ['/invoices', 'Invoicing', 'FAC-000001'],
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
])('%s está en inglés', async (path, title, text) => {
  open(path)
  expect(await screen.findByRole('heading', { level: 1, name: title })).toBeTruthy()
  await within(screen.getByRole('main')).findAllByText(text)
  expect(leftInSpanish()).toEqual([])
})

it('la factura se ve en inglés y se imprime en español', async () => {
  open(invoicePath(3))
  await screen.findByText('Invoice total')
  const labels = () => [...screen.getByRole('main').querySelectorAll('dt, th')].map((el) => el.textContent)
  const onScreen = labels()
  expect(onScreen).toContain('Payment terms')
  expect(screen.getByText('Partial')).toBeTruthy()

  vi.spyOn(window, 'print').mockImplementation(() => {
    window.dispatchEvent(new Event('beforeprint'))
    // Lo que el navegador captura: ya está en español, sin esperar a otro ciclo.
    expect(labels()).toEqual(expect.arrayContaining(['Tipo de comprobante', 'Condición de pago', 'Producto o servicio', 'Total de la factura']))
    expect(labels().filter((label) => label !== 'Total' && english.has(label ?? ''))).toEqual([])
    expect(screen.getByText('Parcial')).toBeTruthy()
    window.dispatchEvent(new Event('afterprint'))
  })
  await userEvent.click(screen.getByRole('button', { name: 'Print' }))
  expect(window.print).toHaveBeenCalledOnce()
  await waitFor(() => expect(labels()).toEqual(onScreen))
})

it('el recibo sale en español también en la vista previa, con la ventana en inglés', async () => {
  open(invoicePath(3))
  await userEvent.click(await screen.findByRole('button', { name: 'Print receipt' }))
  const dialog = screen.getByRole('dialog', { name: 'Receipt' })
  expect(within(dialog).getByLabelText('Paper width')).toBeTruthy()
  const receipt = within(dialog).getByRole('article', { name: 'Recibo' })
  expect(receipt.textContent).toContain('Factura de Consumo')
  expect(receipt.textContent).toContain('PagoCrédito')
  act(() => window.dispatchEvent(new Event('afterprint')))
})
