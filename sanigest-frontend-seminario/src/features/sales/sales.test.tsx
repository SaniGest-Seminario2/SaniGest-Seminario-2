// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { BACK_TO_SALES } from '@/features/invoices/InvoiceDetailPage'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createInvoicesHandlers, resetInvoicesMock } from '@/mocks/invoices'
import { createSalesHandlers, resetSalesMock, saleIdOf } from '@/mocks/sales'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { BOM, tooManyRows } from './model/csv'
import type { Sale, SalesPage } from './model/types'
import { MOCK_LINK_HINT, NOT_A_SALE } from './SaleDetailPage'
import { EMPTY, EXPORT_LABEL, MOCK_BADGE } from './SalesListPage'

/** Pantalla de ventas sobre las rutas reales, con el menú y los mocks de clientes y ventas. Hoy: miércoles 23/12/2026. */

const NOW = new Date('2026-12-23T15:00:00Z')
const LIST_URL = apiUrl('/companies/1/sales')

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  // Solo `Date`: los temporizadores (debounce, MSW) siguen siendo reales.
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
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'VIEWER', membershipStatus: 'ACTIVE', joinedAt: null },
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

/** Registra las URL pedidas a `/sales` sin responder: el mock de `setup` sigue respondiendo. */
function captureRequests(): URL[] {
  const urls: URL[] = []
  server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
  return urls
}

const rows = () => screen.getAllByRole('row').slice(1)
const select = (label: RegExp | string) => screen.getByLabelText(label) as HTMLSelectElement
const input = (label: string) => screen.getByLabelText(label) as HTMLInputElement

describe('listado de ventas', () => {
  it('encabezado, menú después de Facturación, columnas de la maqueta y sin botón de creación', async () => {
    setup('/sales')
    expect(await screen.findByRole('heading', { name: 'Ventas', level: 1 })).toBeTruthy()
    expect(screen.getByText('Consulta las ventas facturadas, independientemente de su cobro.')).toBeTruthy()
    const nav = screen.getByRole('link', { name: 'Ventas' })
    expect(nav.getAttribute('href')).toBe('/sales')
    const invoices = screen.getByRole('link', { name: 'Facturación' })
    expect(invoices.compareDocumentPosition(nav) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    await waitFor(() => expect(rows().length).toBeGreaterThan(0))
    expect(screen.getAllByRole('columnheader').map((h) => h.textContent))
      .toEqual(['Factura', 'Cliente', 'Fecha', 'Condición', 'Total', 'Estado de pago', 'Acciones'])
    expect(screen.queryByRole('button', { name: /nueva|crear/i })).toBeNull()
    expect(screen.getByPlaceholderText('Buscar cliente o factura')).toBeTruthy()
    expect(screen.queryByText(MOCK_BADGE)).toBeNull()
  })

  it('período por defecto: el mes en curso, reflejado en Desde, Hasta y el selector', async () => {
    setup('/sales')
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    expect(urls[0].searchParams.get('from')).toBe('2026-12-01')
    expect(urls[0].searchParams.get('to')).toBe('2026-12-31')
    expect(input('Desde').value).toBe('2026-12-01')
    expect(input('Hasta').value).toBe('2026-12-31')
    expect(select('Período').value).toBe('month')
    // Primera fila: la más reciente (hoy), con el NCF bajo el número.
    await waitFor(() => expect(rows().length).toBe(8))
    expect(within(rows()[0]).getByText('FAC-950001')).toBeTruthy()
    expect(within(rows()[0]).getByText('B0200095001')).toBeTruthy()
    expect(within(rows()[0]).getByText('23/12/2026')).toBeTruthy()
  })

  it('los filtros de la URL van a la petición (búsqueda como search)', async () => {
    const customerId = '00000000-0000-4000-9000-000100000000'
    setup(`/sales?q=Sarai&from=2026-10-01&to=2026-11-30&paymentCondition=CREDIT&paymentStatus=PARTIAL&customerId=${customerId}&page=1`)
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    const params = Object.fromEntries(urls[0].searchParams)
    expect(params).toEqual({
      search: 'Sarai', from: '2026-10-01', to: '2026-11-30', paymentCondition: 'CREDIT', paymentStatus: 'PARTIAL', customerId,
      page: '1', size: '20',
    })
    expect(select('Período').value).toBe('')
    expect(select(/^Condición de pago/).value).toBe('CREDIT')
    expect(select('Estado de pago').value).toBe('PARTIAL')
  })

  it('selector rápido: cambia Desde y Hasta en la URL y en la petición', async () => {
    const { router, user } = setup('/sales')
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    await user.selectOptions(select('Período'), 'Esta semana')
    await waitFor(() => expect(urls.at(-1)?.searchParams.get('from')).toBe('2026-12-21'))
    expect(urls.at(-1)?.searchParams.get('to')).toBe('2026-12-27')
    expect(router.state.location.search).toBe('?from=2026-12-21&to=2026-12-27')
    expect(input('Desde').value).toBe('2026-12-21')
    await user.selectOptions(select('Período'), 'Mes anterior')
    await waitFor(() => expect(input('Desde').value).toBe('2026-11-01'))
    expect(input('Hasta').value).toBe('2026-11-30')
    await user.selectOptions(select('Período'), 'Este año')
    await waitFor(() => expect(input('Desde').value).toBe('2026-01-01'))
    expect(input('Hasta').value).toBe('2026-12-31')
    await user.selectOptions(select('Período'), 'Hoy')
    await waitFor(() => expect(input('Desde').value).toBe('2026-12-23'))
    expect(input('Hasta').value).toBe('2026-12-23')
  })

  it('cambiar un límite deja el período en "Personalizado"', async () => {
    const { router, user } = setup('/sales')
    const urls = captureRequests()
    await waitFor(() => expect(urls.length).toBeGreaterThan(0))
    await user.clear(input('Desde'))
    await user.type(input('Desde'), '2026-12-10')
    const current = () => Object.fromEntries(new URLSearchParams(router.state.location.search))
    await waitFor(() => expect(current()).toEqual({ from: '2026-12-10', to: '2026-12-31' }))
    expect(select('Período').value).toBe('')
  })

  it('un rango invertido avisa y no consulta', async () => {
    const urls: URL[] = []
    server.use(http.get(LIST_URL, ({ request }) => { urls.push(new URL(request.url)) }))
    setup('/sales?from=2026-12-20&to=2026-12-01')
    expect(await screen.findByText(/"Desde" debe ser anterior/)).toBeTruthy()
    expect(urls).toEqual([])
  })

  it('los indicadores son el summary del servidor, sin recalcularlos', async () => {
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
    const card = async (label: string) => (await screen.findByText(label, { selector: 'small' })).closest('div') as HTMLElement
    await waitFor(async () => expect(within(await card('Total vendido')).getByText(/9,999\.99/)).toBeTruthy())
    expect(within(await card('Contado')).getByText(/1,234\.56/)).toBeTruthy()
    expect(within(await card('Crédito')).getByText(/8,765\.43/)).toBeTruthy()
    expect(within(await card('Operaciones')).getByText('77')).toBeTruthy()
    expect(within(await card('Ticket promedio')).getByText(/129\.87/)).toBeTruthy()
    expect(within(await card('Saldo pendiente')).getByText(/4,321\.00/)).toBeTruthy()
  })

  it('estado vacío y paginación', async () => {
    const { router, user } = setup('/sales?from=2026-01-01&to=2026-12-31')
    expect(await screen.findByText('Mostrando 20 de 30 registros')).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Siguiente' }))
    expect(await screen.findByText('Mostrando 10 de 30 registros')).toBeTruthy()
    expect(router.state.location.search).toContain('page=1')
    await user.type(screen.getByPlaceholderText('Buscar cliente o factura'), 'no-existe')
    expect(await screen.findByText(EMPTY)).toBeTruthy()
    expect(router.state.location.search).not.toContain('page=')
  })
})

describe('detalle', () => {
  it('con INVOICES_READ, "Ver detalle" abre la ficha de la factura y vuelve a ventas con los filtros', async () => {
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

  it('sin INVOICES_READ, "Ver detalle" abre la ficha de la venta: cabecera e importes, sin líneas ni "Ver factura"', async () => {
    const { router, user } = setup('/sales?paymentCondition=CREDIT', { permissions: NO_INVOICES })
    await waitFor(() => expect(rows().length).toBeGreaterThan(0))
    // FAC-950002: Carmen Báez 3, crédito cobrado a la mitad.
    const link = within(rows()[0]).getByRole('link', { name: 'Ver detalle' })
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

  it('con el mock activo, sin navegación a /invoices: ficha de la venta y "Ver factura" deshabilitado', async () => {
    vi.stubEnv('VITE_MOCK_SALES', 'true')
    const { user } = setup('/sales')
    expect(await screen.findByText(MOCK_BADGE)).toBeTruthy()
    await waitFor(() => expect(rows().length).toBeGreaterThan(0))
    const link = within(rows()[0]).getByRole('link', { name: 'Ver detalle' })
    expect(link.getAttribute('href')).toBe(`/sales/${saleIdOf(1, 0)}`)
    await user.click(link)
    const card = await screen.findByRole('article', { name: 'Venta FAC-950001' })
    const button = within(card).getByRole('button', { name: 'Ver factura' }) as HTMLButtonElement
    expect(button.disabled).toBe(true)
    expect(button.title).toBe(MOCK_LINK_HINT)
  })

  it('una venta que no existe (o un borrador) responde "no existe"', async () => {
    setup('/sales/00000000-0000-4000-a500-000199999999', { permissions: NO_INVOICES })
    expect(await screen.findByText(NOT_A_SALE)).toBeTruthy()
  })
})

describe('exportar CSV', () => {
  function spyDownload() {
    const blobs: Blob[] = []
    Object.assign(URL, { createObjectURL: vi.fn((b: Blob) => { blobs.push(b); return 'blob:x' }), revokeObjectURL: vi.fn() })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    return { blobs, click }
  }

  it('descarga lo filtrado (todas las páginas) con BOM y ";"', async () => {
    const { blobs, click } = spyDownload()
    const { user } = setup('/sales?from=2026-01-01&to=2026-12-31&paymentCondition=CREDIT', { permissions: ACCOUNTANT })
    const urls = captureRequests()
    await screen.findByText('Mostrando 20 de 20 registros')
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    await waitFor(() => expect(click).toHaveBeenCalledTimes(1))
    const exportRequest = urls.find((u) => u.searchParams.get('size') === '100')
    expect(exportRequest?.searchParams.get('paymentCondition')).toBe('CREDIT')
    const bytes = new Uint8Array(await blobs[0].arrayBuffer())
    expect([...bytes.slice(0, 3)]).toEqual([0xef, 0xbb, 0xbf])
    const text = new TextDecoder().decode(bytes)
    expect(text.startsWith(BOM)).toBe(false) // TextDecoder quita el BOM al decodificar.
    const lines = text.split('\r\n')
    expect(lines.length).toBe(21)
    expect(lines[0]).toBe('"Factura";"NCF";"Cliente";"Fecha";"Condición";"Total";"Acreditado";"Cobrado";"Saldo";"Estado de pago"')
    expect(lines.slice(1).every((l) => l.includes('"Crédito"'))).toBe(true)
    expect(lines[1]).toMatch(/^"FAC-950002";"B0100095002";"[^"]+";"2026-12-20";"Crédito";"4130\.00";"0\.00";"2065\.00";"2065\.00";"Parcial"$/)
  })

  it('con más de 5.000 filas avisa y no descarga', async () => {
    const { click } = spyDownload()
    const { user } = setup('/sales', { extra: 5000, permissions: ACCOUNTANT })
    await screen.findByText(/de 5,008 registros/)
    await user.click(screen.getByRole('button', { name: EXPORT_LABEL }))
    expect(await screen.findByText(tooManyRows(5008))).toBeTruthy()
    expect(click).not.toHaveBeenCalled()
  })
})

describe('permisos', () => {
  it('un rol con SALES_READ (sin facturación) ve el módulo', async () => {
    setup('/sales', { permissions: ['SALES_READ'] })
    expect(await screen.findByRole('heading', { name: 'Ventas', level: 1 })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ventas' })).toBeTruthy()
  })

  it('"Exportar CSV" exige REPORTS_EXPORT: VIEWER consulta pero no descarga', async () => {
    setup('/sales')
    await screen.findByRole('table')
    expect(screen.queryByRole('button', { name: EXPORT_LABEL })).toBeNull()
    cleanup()
    setup('/sales', { permissions: ACCOUNTANT })
    expect(await screen.findByRole('button', { name: EXPORT_LABEL })).toBeTruthy()
  })

  it('sin SALES_READ: sin menú y la ruta da "Sin acceso"', async () => {
    setup('/sales', { permissions: ['PURCHASES_READ', 'SUPPLIERS_READ'] })
    expect(await screen.findByRole('heading', { name: /acceso/i })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ventas' })).toBeNull()
  })

  it('con el flag apagado, la ruta no existe y no hay menú', async () => {
    vi.stubEnv('VITE_FEATURE_SALES', 'false')
    setup('/sales')
    expect(await screen.findByText(/no encontrada/i)).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Ventas' })).toBeNull()
  })
})
