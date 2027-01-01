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
import { createReport606Handlers, mockReport606 } from '@/mocks/report606'
import { respondWith } from '@/mocks/mockSupport'
import { downloadFile } from '@/shared/lib/download'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { costTypeLabel } from '@/services/reports/report606'
import { defaultMonth, dueDate, offeredMonths } from '@/services/reports/taxReport'
import { NO_ROWS, DOWNLOAD_TXT } from '@/constants/reports'

vi.mock('@/shared/lib/download', () => ({ downloadFile: vi.fn() }))

/** 606 on the real route, with its mock. Today: 23/12/2026. */

const READ = ['REPORTS_READ', 'DGII_MODULES', 'FINANCE_READ', 'PURCHASES_READ', 'EXPENSES_READ']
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

function setup(permissions: string[] = ALL, path = '/reports/606') {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createReport606Handlers({ latencyMs: 0 }), ...createTaxFilingHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { user: userEvent.setup(), router }
}

const serveReport606 = (change: object) =>
  server.use(http.get(apiUrl('/companies/1/reports/606'), () => ok({ ...mockReport606('2026-11'), ...change })))

describe('606', () => {
  it('opens the previous month, says what needs fixing and downloads the rest', async () => {
    const { user } = setup()
    expect(await screen.findByRole('heading', { name: '606 de noviembre de 2026' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Mes anterior' })).toBeNull()
    expect(screen.getByText(/4 de 5 registros van en el archivo.*15\/12\/2026/)).toBeTruthy()
    expect(within(screen.getByRole('table', { name: 'Comprobantes del 606' })).getAllByRole('row')).toHaveLength(6)
    expect(screen.getByRole('link', { name: 'Completar proveedor' }).getAttribute('href')).toBe('/suppliers/s-3/edit')
    expect(screen.getByText(/Hay un borrador/)).toBeTruthy()
    // What was taken to cost is not creditable in advance.
    expect(screen.getByText('ITBIS por adelantar').nextElementSibling?.textContent).toBe('RD$ 2,520.00')
    expect(screen.getByText('Propina legal: 150.00')).toBeTruthy()
    expect(screen.getByText('Llevado al costo: 270.00')).toBeTruthy()
    expect(within(screen.getByRole('table', { name: 'Fuera del 606' })).getByText('No tiene NCF')).toBeTruthy()
    const withheld = within(screen.getByRole('table', { name: 'Retenido a proveedores en el mes' }))
    expect(withheld.getByText('IR-17')).toBeTruthy()
    expect(withheld.getByText('IT-1')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: DOWNLOAD_TXT }))
    await waitFor(() => expect(downloadFile).toHaveBeenCalledOnce())
    const [name, content] = vi.mocked(downloadFile).mock.calls[0]
    expect(name).toBe('DGII_F_606_130862346_202611.TXT')
    expect(content.size).toBeGreaterThan(0)
  })

  it('the chosen month stays in the URL; without records it is filed at zero', async () => {
    const { user, router } = setup()
    await user.selectOptions(await screen.findByLabelText('Mes'), '2026-09')
    expect(await screen.findByText(new RegExp(`${NO_ROWS}.*en cero.*15/10/2026`))).toBeTruthy()
    expect(router.state.location.search).toBe('?month=2026-09')
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('a future or invalid month in the URL opens the previous one', async () => {
    setup(ALL, '/reports/606?month=2027-01')
    expect(await screen.findByRole('heading', { name: '606 de noviembre de 2026' })).toBeTruthy()
  })

  it("without the company's RNC it is not downloaded", async () => {
    setup()
    serveReport606({ taxId: null })
    expect(await screen.findByText('Falta el RNC de la empresa')).toBeTruthy()
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('if the download fails it says so and saves nothing', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/1/reports/606/file'), () => respondWith(503, false, 'Servicio no disponible', null)))
    await user.click(await screen.findByRole('button', { name: DOWNLOAD_TXT }))
    expect((await screen.findAllByRole('alert')).length).toBeGreaterThan(0)
    await waitFor(() => expect(screen.getByRole('button', { name: DOWNLOAD_TXT }).hasAttribute('disabled')).toBe(false))
    expect(downloadFile).not.toHaveBeenCalled()
  })

  it('without REPORTS_EXPORT it is not downloaded', async () => {
    setup(READ)
    await screen.findByRole('heading', { name: '606 de noviembre de 2026' })
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('a company from another country has the financial reports, but none of the DGII formats', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    const other = [...ALL, 'INVOICES_READ', 'PAYMENTS_READ'].filter((part) => part !== 'DGII_MODULES')
    setup(other, '/reports/month-closing')
    expect(await screen.findByRole('tab', { name: 'Estado de resultados' })).toBeTruthy()
    for (const name of ['606', '607', '608', 'IT-1']) expect(screen.queryByRole('tab', { name })).toBeNull()
    cleanup()
    for (const path of ['/reports/606', '/reports/607', '/reports/608', '/reports/it1', '/purchases/received', '/team/receipts']) {
      setup([...other, 'COMPANY_READ', 'COMPANY_SETTINGS_READ'], path)
      expect(await screen.findByText(/Sin acceso/i), path).toBeTruthy()
      cleanup()
    }
  })

  it('without seeing expenses there is no 606', async () => {
    setup(ALL.filter((part) => part !== 'EXPENSES_READ'))
    expect(await screen.findByText(/Sin acceso/i)).toBeTruthy()
    expect(screen.queryByRole('tab', { name: '606' })).toBeNull()
  })
})

describe('606 months and codes', () => {
  it('offers from the current month backwards and is due on the 15th of the next one', () => {
    expect(offeredMonths('2026-01-10').slice(0, 2)).toEqual(['2026-01', '2025-12'])
    expect(defaultMonth('2026-01-10')).toBe('2025-12')
    expect(dueDate('2026-12')).toBe('2027-01-15')
  })

  it('the eleven expense types have a name', () => {
    for (let code = 1; code <= 11; code++) expect(costTypeLabel(String(code).padStart(2, '0'))).toContain(' · ')
  })
})
