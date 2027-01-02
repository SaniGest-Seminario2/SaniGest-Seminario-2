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
import { BACK_TO_SALES } from '@/constants/invoices'
import { MOCK_LINK_HINT, NOT_A_SALE, EMPTY, EXPORT_LABEL, MOCK_BADGE } from '@/constants/sales'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { createSalesHandlers, resetSalesMock, saleIdOf } from '@/mocks/sales'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { BOM, tooManyRows } from '@/services/sales/salesCsv'
import type { Sale, SalesPage } from '@/types/sales'

/** Sales screen on the real routes, with the menu and the customer and sales mocks. Today: Wednesday 23/12/2026. */

const NOW = new Date('2026-12-23T15:00:00Z')
const LIST_URL = apiUrl('/companies/1/sales')

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  // Only `Date`: the timers (debounce, MSW) are still real.
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  vi.stubEnv('VITE_FEATURE_SALES', 'true')
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
  vi.stubEnv('VITE_MOCK_SALES', 'false')
})
afterEach(() => {
  server.resetHandlers()
  resetSalesMock()
  resetCustomersMock()
  resetInvoicesMock()
  vi.unstubAllEnvs()
  vi.useRealTimers()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

const VIEWER = ['SALES_READ', 'INVOICES_READ', 'CUSTOMERS_READ', 'RECEIVABLES_READ', 'PAYMENTS_READ']
const ACCOUNTANT = [...VIEWER, 'REPORTS_EXPORT']
const NO_INVOICES = ['SALES_READ', 'CUSTOMERS_READ']

function setup(entry: string, { permissions = VIEWER, extra = 0 } = {}) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'VIEWER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createSalesHandlers({ latencyMs: 0, extra }),
    ...createCustomersHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, user: userEvent.setup() }
}

/** Records the URLs requested from `/sales` without answering: `setup`'s mock still answers. */
function captureRequests(): URL[] {
  const urls: URL[] = []
  server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
  return urls
}

const getRows = () => screen.getAllByRole('row').slice(1)
const getSelect = (label: RegExp | string) => screen.getByLabelText(label) as HTMLSelectElement
const getInput = (label: string) => screen.getByLabelText(label) as HTMLInputElement

describe('sales list', () => {
  it('header, menu after Facturación, mockup columns and no creation button', async () => {
    setup('/sales')
    expect(await screen.findByRole('heading', { name: 'Ventas', level: 1 })).toBeTruthy()
    expect(screen.getByText('Consulta las ventas facturadas, independientemente de su cobro.')).toBeTruthy()
    const nav = screen.getByRole('link', { name: 'Ventas' })
    expect(nav.getAttribute('href')).toBe('/sales')
    const invoices = screen.getByRole('link', { name: 'Facturación' })
    expect(invoices.compareDocumentPosition(nav) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    await waitFor(() => expect(getRows().length).toBeGreaterThan(0))
    expect(screen.getAllByRole('columnheader').map((element) => element.textContent))
      .toEqual(['Factura', 'Cliente', 'Fecha', 'Condición', 'Total', 'Estado de pago', 'Acciones'])
    expect(screen.queryByRole('button', { name: /nueva|crear/i })).toBeNull()
    expect(screen.getByPlaceholderText('Buscar cliente o factura')).toBeTruthy()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('default period: the current month, reflected in Desde, Hasta and the selector', async () => {
    setup('/sales')
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(urls[0].searchParams.get('from')).toBe('2026-12-01')
    expect(urls[0].searchParams.get('to')).toBe('2026-12-31')
    expect(getInput('Desde').value).toBe('2026-12-01')
    expect(getInput('Hasta').value).toBe('2026-12-31')
    expect(getSelect('Período').value).toBe('month')
    // First row: the most recent one (today), with the NCF under the number.
    await waitFor(() => expect(getRows().length).toBe(8))
    expect(within(getRows()[0]).getByText('FAC-950001')).toBeTruthy()
    expect(within(getRows()[0]).getByText('B0200095001')).toBeTruthy()
    expect(within(getRows()[0]).getByText('23/12/2026')).toBeTruthy()
  })

  it('the URL filters go to the request (the search as search)', async () => {
    const customerId = '00000000-0000-4000-9000-000100000000'
    setup(`/sales?q=Sarai&from=2026-10-01&to=2026-11-30&paymentCondition=CREDIT&paymentStatus=PARTIAL&customerId=${customerId}&page=1`)
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    const params = Object.fromEntries(urls[0].searchParams)
    expect(params).toEqual({
      search: 'Sarai', from: '2026-10-01', to: '2026-11-30', paymentCondition: 'CREDIT', paymentStatus: 'PARTIAL', customerId,
      page: '1', size: '10',
    })
    expect(getSelect('Período').value).toBe('')
    expect(getSelect(/^Condición de pago/).value).toBe('CREDIT')
    expect(getSelect('Estado de pago').value).toBe('PARTIAL')
  })

  it('quick selector: changes Desde and Hasta in the URL and in the request', async () => {
    const { router, user } = setup('/sales')
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    await user.selectOptions(getSelect('Período'), 'Esta semana')
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('from')).toBe('2026-12-21'))
    expect(urls.at(-1)?.searchParams.get('to')).toBe('2026-12-27')
    expect(router.state.location.search).toBe('?from=2026-12-21&to=2026-12-27')
    expect(getInput('Desde').value).toBe('2026-12-21')
    await user.selectOptions(getSelect('Período'), 'Mes anterior')
    await waitFor(() => expect(getInput('Desde').value).toBe('2026-11-01'))
    expect(getInput('Hasta').value).toBe('2026-11-30')
    await user.selectOptions(getSelect('Período'), 'Este año')
    await waitFor(() => expect(getInput('Desde').value).toBe('2026-01-01'))
    expect(getInput('Hasta').value).toBe('2026-12-31')
    await user.selectOptions(getSelect('Período'), 'Hoy')
    await waitFor(() => expect(getInput('Desde').value).toBe('2026-12-23'))
    expect(getInput('Hasta').value).toBe('2026-12-23')
  })

  it('changing a boundary leaves the period at "Personalizado"', async () => {
    const { router, user } = setup('/sales')
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    await user.clear(getInput('Desde'))
    await user.type(getInput('Desde'), '2026-12-10')
    const currentQuery = () => Object.fromEntries(new URLSearchParams(router.state.location.search))
    await waitFor(() => expect(currentQuery()).toEqual({ from: '2026-12-10', to: '2026-12-31' }))
    expect(getSelect('Período').value).toBe('')
  })

  it('an inverted range warns and does not query', async () => {
    const urls: URL[] = []
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    setup('/sales?from=2026-12-20&to=2026-12-01')
    expect(await screen.findByText(/"Desde" debe ser anterior/)).toBeTruthy()
    expect(urls).toEqual([])
  })

  it("the indicators are the server's summary, without recalculating them", async () => {
    const row: Sale = {
      invoiceId: saleIdOf(1, 0), number: 'FAC-950001', ncf: 'B0200095001', receiptType: 'CONSUMIDOR_FINAL', customerId: 'c',
      customerName: 'Sarai Rodríguez', issueDate: '2026-12-23', paymentCondition: 'CASH', total: '100.00', credited: '0.00', collected: '100.00',
      balance: '0.00', paymentStatus: 'PAID',
    }
    const page: SalesPage = {
      items: [row], page: 0, size: 20, totalElements: 1, totalPages: 1,
      summary: { total: '9999.99', cash: '1234.56', credit: '8765.43', count: 77, averageTicket: '129.87', outstanding: '4321.00' },
    }
    setup('/sales')
    server.use(http.get(LIST_URL, () => ok(page)))
    const findCard = async (label: string) => (await screen.findByText(label, { selector: 'small' })).closest('div') as HTMLElement
    await waitFor(async () => expect(within(await findCard('Total vendido')).getByText(/9,999\.99/)).toBeTruthy())
    expect(within(await findCard('Contado')).getByText(/1,234\.56/)).toBeTruthy()
    expect(within(await findCard('Crédito')).getByText(/8,765\.43/)).toBeTruthy()
    expect(within(await findCard('Operaciones')).getByText('77')).toBeTruthy()
    expect(within(await findCard('Ticket promedio')).getByText(/129\.87/)).toBeTruthy()
    expect(within(await findCard('Saldo pendiente')).getByText(/4,321\.00/)).toBeTruthy()
  })

  it('empty state and pagination', async () => {
    const { router, user } = setup('/sales?from=2026-01-01&to=2026-12-31')
    expect(await screen.findByText('Mostrando 10 de 30 registros')).toBeTruthy()
    const firstRow = getRows()[0].textContent
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    await waitFor(() => expect(getRows()[0].textContent).not.toBe(firstRow))
    expect(getRows()).toHaveLength(10)
    expect(router.state.location.search).toContain('page=1')
    await user.type(screen.getByPlaceholderText('Buscar cliente o factura'), 'no-existe')
    expect(await screen.findByText(EMPTY)).toBeTruthy()
    expect(router.state.location.search).not.toContain('page=')
  })
})

describe('detail', () => {
  it('with INVOICES_READ, "Ver detalle" opens the invoice\'s detail page and returns to sales with the filters', async () => {
    const invoiceId = '00000000-0000-4000-c000-000100000000'
    const { router, user } = setup('/sales?paymentCondition=CASH')
    server.use(...createInvoicesHandlers({ latencyMs: 0 }), http.get(LIST_URL, ({ request }) => {
      const url = new URL(request.url)
      return ok({
        items: [{
          invoiceId, number: 'FAC-000001', ncf: 'B0200000001', receiptType: 'CONSUMIDOR_FINAL', customerId: 'c', customerName: 'Sarai',
          issueDate: '2026-12-23', paymentCondition: url.searchParams.get('paymentCondition') ?? 'CASH', total: '1.00', credited: '0.00', collected: '1.00',
          balance: '0.00', paymentStatus: 'PAID',
        }],
        page: 0, size: 20, totalElements: 1, totalPages: 1,
        summary: { total: '1.00', cash: '1.00', credit: '0.00', count: 1, averageTicket: '1.00', outstanding: '0.00' },
      })
    }))
    const link = await screen.findByRole('link', { name: 'Ver detalle' })
    expect(link.getAttribute('href')).toBe(`/invoices/${invoiceId}`)
    await user.click(link)
    await waitFor(() => expect(router.state.location.pathname).toBe(`/invoices/${invoiceId}`))
    const back = await screen.findByRole('link', { name: BACK_TO_SALES })
    expect(back.getAttribute('href')).toBe('/sales?paymentCondition=CASH')
    await user.click(back)
    await waitFor(() => expect(router.state.location.search).toBe('?paymentCondition=CASH'))
  })

  it('without INVOICES_READ, "Ver detalle" opens the sale\'s detail page: header and amounts, without lines or "Ver factura"', async () => {
    const { router, user } = setup('/sales?paymentCondition=CREDIT', { permissions: NO_INVOICES })
    await waitFor(() => expect(getRows().length).toBeGreaterThan(0))
    // FAC-950002: Carmen Báez 3, credit half collected.
    const link = within(getRows()[0]).getByRole('link', { name: 'Ver detalle' })
    expect(link.getAttribute('href')).toBe(`/sales/${saleIdOf(1, 1)}`)
    await user.click(link)
    const card = await screen.findByRole('article', { name: 'Venta FAC-950002' })
    expect(router.state.location.pathname).toBe(`/sales/${saleIdOf(1, 1)}`)
    expect(within(card).getByRole('heading', { name: /FAC-950002 ·/ })).toBeTruthy()
    for (const label of ['Número', 'NCF', 'Tipo de comprobante', 'Cliente', 'Fecha de emisión', 'Condición', 'Total', 'Cobrado', 'Saldo']) {
      expect(within(card).getByText(label)).toBeTruthy()
    }
    expect(within(card).getByText('B0100095002')).toBeTruthy()
    expect(within(card).getAllByText(/2,065\.00/).length).toBe(2)
    expect(within(card).queryByText('Ver factura')).toBeNull()
    expect(within(card).queryByRole('table')).toBeNull()
    const back = within(card).getByRole('link', { name: BACK_TO_SALES })
    expect(back.getAttribute('href')).toBe('/sales?paymentCondition=CREDIT')
    await user.click(back)
    await waitFor(() => expect(router.state.location.search).toBe('?paymentCondition=CREDIT'))
  })

  it('with the mock on, no navigation to /invoices: the sale\'s detail page and "Ver factura" disabled', async () => {
    vi.stubEnv('VITE_MOCK_SALES', 'true')
    const { user } = setup('/sales')
    expect(await screen.findByText(MOCK_BADGE)).toBeTruthy()
    await waitFor(() => expect(getRows().length).toBeGreaterThan(0))
    const link = within(getRows()[0]).getByRole('link', { name: 'Ver detalle' })
    expect(link.getAttribute('href')).toBe(`/sales/${saleIdOf(1, 0)}`)
    await user.click(link)
    const card = await screen.findByRole('article', { name: 'Venta FAC-950001' })
    const button = within(card).getByRole('button', { name: 'Ver factura' }) as HTMLButtonElement
    expect(button.disabled).toBe(true)
    expect(button.title).toBe(MOCK_LINK_HINT)
  })

  it('a sale that does not exist (or a draft) answers "no existe"', async () => {
    setup('/sales/00000000-0000-4000-a500-000199999999', { permissions: NO_INVOICES })
    expect(await screen.findByText(NOT_A_SALE)).toBeTruthy()
  })
})

describe('export CSV', () => {
  function spyDownload() {
    const blobs: Blob[] = []
    Object.assign(URL, { createObjectURL: vi.fn((blob: Blob) => { blobs.push(blob); return 'blob:x' }), revokeObjectURL: vi.fn() })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    return { blobs, click }
  }

  it('downloads what is filtered (every page) with BOM and ";"', async () => {
    const { blobs, click } = spyDownload()
    const { user } = setup('/sales?from=2026-01-01&to=2026-12-31&paymentCondition=CREDIT', { permissions: ACCOUNTANT })
    const urls = captureRequests()
    await screen.findByText('Mostrando 10 de 20 registros')
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1))
    const exportRequest = urls.find((url) => url.searchParams.get('size') === '100')
    expect(exportRequest?.searchParams.get('paymentCondition')).toBe('CREDIT')
    const bytes = new Uint8Array(await blobs[0].arrayBuffer())
    expect([...bytes.slice(0, 3)]).toEqual([0xef, 0xbb, 0xbf])
    const text = new TextDecoder().decode(bytes)
    expect(text.startsWith(BOM)).toBe(false) // TextDecoder removes the BOM when decoding.
    const lines = text.split('\r\n')
    expect(lines.length).toBe(21)
    expect(lines[0]).toBe('"Factura";"NCF";"Cliente";"Fecha";"Condición";"Total";"Acreditado";"Cobrado";"Saldo";"Estado de pago"')
    expect(lines.slice(1).every((line) => line.includes('"Crédito"'))).toBe(true)
    expect(lines[1]).toMatch(/^"FAC-950002";"B0100095002";"[^"]+";"2026-12-20";"Crédito";"4130\.00";"0\.00";"2065\.00";"2065\.00";"Parcial"$/)
  })

  it('with more than 5,000 rows it warns and does not download', async () => {
    const { click } = spyDownload()
    const { user } = setup('/sales', { extra: 5000, permissions: ACCOUNTANT })
    await screen.findByText(/de 5,008 registros/)
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    expect(await screen.findByText(tooManyRows(5008))).toBeTruthy()
    expect(click).not.toHaveBeenCalled()
  })
})

describe('permissions', () => {
  it('a role with SALES_READ (without invoicing) sees the module', async () => {
    setup('/sales', { permissions: ['SALES_READ'] })
    expect(await screen.findByRole('heading', { name: 'Ventas', level: 1 })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ventas' })).toBeTruthy()
  })

  it('"Exportar CSV" requires REPORTS_EXPORT: VIEWER views but does not download', async () => {
    setup('/sales')
    await screen.findByRole('table')
    expect(screen.queryByRole('button', { name: EXPORT_LABEL })).toBeNull()
    cleanup()
    setup('/sales', { permissions: ACCOUNTANT })
    expect(await screen.findByRole('button', { name: EXPORT_LABEL })).toBeTruthy()
  })

  it('without SALES_READ: no menu and the route gives "Sin acceso"', async () => {
    setup('/sales', { permissions: ['PURCHASES_READ', 'SUPPLIERS_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ventas' })).toBeNull()
  })

  it('with the flag off, the route does not exist and there is no menu', async () => {
    vi.stubEnv('VITE_FEATURE_SALES', 'false')
    setup('/sales')
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ventas' })).toBeNull()
  })
})
