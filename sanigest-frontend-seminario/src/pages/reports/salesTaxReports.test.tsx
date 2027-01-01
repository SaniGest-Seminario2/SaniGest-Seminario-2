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
import { createSalesTaxReportHandlers, mockReport607, mockReport608 } from '@/mocks/salesTaxReports'
import { downloadFile } from '@/shared/lib/download'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { CONSUMER_SUMMARY, DOWNLOAD_TXT } from '@/constants/reports'
import { ONLY_CONSUMER } from '@/services/reports/officialTexts'

vi.mock('@/shared/lib/download', () => ({ downloadFile: vi.fn() }))

/** 607 and 608 on their real route, with their mock. Today: 23/12/2026. */

const READ = ['REPORTS_READ', 'DGII_MODULES', 'FINANCE_READ', 'INVOICES_READ', 'PAYMENTS_READ']
const ALL = [...READ, 'REPORTS_EXPORT']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-12-23T15:00:00Z'))
  vi.stubEnv('VITE_FEATURE_REPORTS', 'true')
  vi.mocked(downloadFile).mockClear()
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(path: string, permissions: string[] = ALL) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createSalesTaxReportHandlers({ latencyMs: 0 }), ...createTaxFilingHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { user: userEvent.setup(), router }
}

const serveReport607 = (change: object) =>
  server.use(http.get(apiUrl('/companies/1/reports/607'), () => ok({ ...mockReport607('2026-11'), ...change })))
const serveReport608 = (change: object) =>
  server.use(http.get(apiUrl('/companies/1/reports/608'), () => ok({ ...mockReport608('2026-11'), ...change })))

async function downloadReport(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: DOWNLOAD_TXT }))
  await waitFor(() => expect(downloadFile).toHaveBeenCalledOnce())
  return vi.mocked(downloadFile).mock.calls[0][0]
}

describe('607', () => {
  it("shows the previous month's sales, what will not go in the file and the consumer sales summary", async () => {
    const { user } = setup('/reports/607')
    expect(await screen.findByRole('heading', { name: '607 de noviembre de 2026' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Mes anterior' })).toBeNull()
    expect(screen.getByText(/3 de 4 registros van en el archivo.*15\/12\/2026/)).toBeTruthy()
    const rows = within(screen.getByRole('table', { name: 'Comprobantes del 607' }))
    expect(rows.getByRole('link', { name: 'B0400000001' }).getAttribute('href')).toBe('/invoices/i-1')
    expect(rows.getByText('Modifica B0100000001')).toBeTruthy()
    expect(rows.getByText('De otro mes: se reenvía por la retención')).toBeTruthy()
    expect(rows.getAllByText('Ingresos por arrendamientos')).toHaveLength(2)
    expect(rows.getByText('Propina legal: 1,000.00')).toBeTruthy()
    expect(screen.getByText(/B0200000009 de Ángel Pérez: El cliente no tenía RNC/)).toBeTruthy()
    expect(screen.getByText(/Hay un borrador/)).toBeTruthy()
    expect(screen.getByText(/2 comprobantes electrónicos/)).toBeTruthy()
    const consumer = within(screen.getByRole('table', { name: CONSUMER_SUMMARY }))
    expect(consumer.getByText('38')).toBeTruthy()
    expect(consumer.getByText('Efectivo, con ITBIS y demás impuestos')).toBeTruthy()
    expect(consumer.queryByText(/^Venta a crédito/)).toBeNull()
    expect(consumer.getByText('Propina legal').nextElementSibling?.textContent).toBe('RD$ 9,500.00')
    expect(consumer.queryByText('Impuesto selectivo')).toBeNull()
    expect(await downloadReport(user)).toBe('DGII_F_607_130862346_202611.TXT')
  })

  it('with only consumer invoices it says what to tick in the Oficina Virtual', async () => {
    setup('/reports/607')
    serveReport607({ rows: [] })
    expect(await screen.findByText((text) => text.includes(ONLY_CONSUMER))).toBeTruthy()
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('without sales it is filed at zero', async () => {
    setup('/reports/607?month=2026-09')
    expect(await screen.findByText(/No hay ventas que enviar.*en cero.*15\/10\/2026/)).toBeTruthy()
    expect(screen.queryByRole('table')).toBeNull()
  })

  it("without the company's RNC it is not downloaded", async () => {
    setup('/reports/607')
    serveReport607({ taxId: null })
    expect(await screen.findByText('Falta el RNC de la empresa')).toBeTruthy()
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('without REPORTS_EXPORT it is not downloaded', async () => {
    setup('/reports/607', READ)
    await screen.findByRole('heading', { name: '607 de noviembre de 2026' })
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })
})

describe('608', () => {
  it('lists the voided ranges, warns about those without a type and downloads the rest', async () => {
    const { user } = setup('/reports/608')
    expect(await screen.findByRole('heading', { name: '608 de noviembre de 2026' })).toBeTruthy()
    expect(screen.getByText(/11 números van en el archivo.*15\/12\/2026/)).toBeTruthy()
    const rows = within(screen.getByRole('table', { name: 'Comprobantes del 608' }))
    expect(rows.getByText(/B0200000091 a B0200000100/)).toBeTruthy()
    expect(rows.getByText('10 · Pérdida o hurto de talonarios')).toBeTruthy()
    expect(screen.getByText('Hay anulaciones sin tipo')).toBeTruthy()
    expect(await downloadReport(user)).toBe('DGII_F_608_130862346_202611.TXT')
  })

  it('with more numbers than the DGII allows there is no file', async () => {
    setup('/reports/608')
    serveReport608({ records: 5000 })
    expect(await screen.findByText('Son demasiados números para un archivo')).toBeTruthy()
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('without voided numbers it is filed at zero', async () => {
    setup('/reports/608?month=2026-09')
    expect(await screen.findByText(/No anulaste comprobantes.*en cero.*15\/10\/2026/)).toBeTruthy()
  })
})

it.each(['/reports/607', '/reports/608'])('without seeing the collections there is no %s', async (path) => {
  setup(path, ALL.filter((part) => part !== 'PAYMENTS_READ'))
  expect(await screen.findByText(/Sin acceso/i)).toBeTruthy()
  expect(screen.queryByRole('tab', { name: '607' })).toBeNull()
})
