// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createReport606Handlers, mockReport606 } from '@/mocks/report606'
import { respond } from '@/mocks/support'
import { downloadFile } from '@/shared/lib/download'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { costTypeLabel } from './model/report606'
import { defaultMonth, dueDate, offeredMonths } from './model/taxReport'
import { NO_ROWS } from './Report606Panel'
import { DOWNLOAD_TXT } from './TaxReport'

vi.mock('@/shared/lib/download', () => ({ downloadFile: vi.fn() }))

/** 606 sobre la ruta real, con su mock. Hoy: 23/12/2026. */

const READ = ['REPORTS_READ', 'FINANCE_READ', 'PURCHASES_READ', 'EXPENSES_READ']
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
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: null },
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

const respondWith = (change: object) =>
  server.use(http.get(apiUrl('/companies/1/reports/606'), () => ok({ ...mockReport606('2026-11'), ...change })))

describe('606', () => {
  it('abre el mes anterior, dice qué falta corregir y descarga el resto', async () => {
    const { user } = setup()
    expect(await screen.findByRole('heading', { name: '606 de noviembre de 2026' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Mes anterior' })).toBeNull()
    expect(screen.getByText(/4 de 5 registros van en el archivo.*15\/12\/2026/)).toBeTruthy()
    expect(within(screen.getByRole('table', { name: 'Comprobantes del 606' })).getAllByRole('row')).toHaveLength(6)
    expect(screen.getByRole('link', { name: 'Completar proveedor' }).getAttribute('href')).toBe('/suppliers/s-3/edit')
    expect(screen.getByText(/Hay un borrador/)).toBeTruthy()
    // Lo llevado al costo no se adelanta.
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

  it('el mes elegido queda en la URL; sin registros se declara en cero', async () => {
    const { user, router } = setup()
    await user.selectOptions(await screen.findByLabelText('Mes'), '2026-09')
    expect(await screen.findByText(new RegExp(`${NO_ROWS}.*en cero.*15/10/2026`))).toBeTruthy()
    expect(router.state.location.search).toBe('?month=2026-09')
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('un mes futuro o inválido en la URL abre el anterior', async () => {
    setup(ALL, '/reports/606?month=2027-01')
    expect(await screen.findByRole('heading', { name: '606 de noviembre de 2026' })).toBeTruthy()
  })

  it('sin el RNC de la empresa no se descarga', async () => {
    setup()
    respondWith({ taxId: null })
    expect(await screen.findByText('Falta el RNC de la empresa')).toBeTruthy()
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('si la descarga falla lo dice y no guarda nada', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/1/reports/606/file'), () => respond(503, false, 'Servicio no disponible', null)))
    await user.click(await screen.findByRole('button', { name: DOWNLOAD_TXT }))
    expect((await screen.findAllByRole('alert')).length).toBeGreaterThan(0)
    await waitFor(() => expect(screen.getByRole('button', { name: DOWNLOAD_TXT }).hasAttribute('disabled')).toBe(false))
    expect(downloadFile).not.toHaveBeenCalled()
  })

  it('sin REPORTS_EXPORT no se descarga', async () => {
    setup(READ)
    await screen.findByRole('heading', { name: '606 de noviembre de 2026' })
    expect(screen.queryByRole('button', { name: DOWNLOAD_TXT })).toBeNull()
  })

  it('sin ver gastos no hay 606', async () => {
    setup(ALL.filter((p) => p !== 'EXPENSES_READ'))
    expect(await screen.findByText(/Sin acceso/i)).toBeTruthy()
    expect(screen.queryByRole('tab', { name: '606' })).toBeNull()
  })
})

describe('meses y códigos del 606', () => {
  it('ofrece del mes en curso hacia atrás y vence el 15 del siguiente', () => {
    expect(offeredMonths('2026-01-10').slice(0, 2)).toEqual(['2026-01', '2025-12'])
    expect(defaultMonth('2026-01-10')).toBe('2025-12')
    expect(dueDate('2026-12')).toBe('2027-01-15')
  })

  it('los once tipos de gasto tienen nombre', () => {
    for (let code = 1; code <= 11; code++) expect(costTypeLabel(String(code).padStart(2, '0'))).toContain(' · ')
  })
})
