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
import { createMonthClosingHandlers } from '@/mocks/monthClosing'
import { maskedConflict } from '@/mocks/mockSupport'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { closableMonths, endOfMonth, monthLabel, reopenableMonths, type MonthClosing } from '@/services/reports/monthClosing'
import { NOTHING_CLOSED, STATE_CHANGED } from '@/constants/reports'

/** Month close on the real route, with its mock. Today: 23/12/2026. */

const VIEW = ['REPORTS_READ', 'FINANCE_READ']
const ALL = [...VIEW, 'MONTHS_CLOSE', 'MONTHS_REOPEN']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-12-23T15:00:00Z'))
  vi.stubEnv('VITE_FEATURE_REPORTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(permissions: string[] = ALL) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'OWNER', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createMonthClosingHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: ['/reports/month-closing'] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return userEvent.setup()
}

async function closeNovember(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Cerrar mes' }))
  await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cerrar noviembre de 2026' }))
}

describe('month closing', () => {
  it('closes the last finished month and later reopens it with a reason', async () => {
    const user = setup()
    expect(await screen.findByRole('heading', { name: NOTHING_CLOSED })).toBeTruthy()
    expect(screen.getByRole('tab', { name: 'Cierre de mes' }).getAttribute('aria-selected')).toBe('true')
    expect(screen.queryByRole('button', { name: 'Mes anterior' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Reabrir mes' })).toBeNull()

    await closeNovember(user)
    expect(await screen.findByRole('heading', { name: 'Libros cerrados hasta el 30/11/2026' })).toBeTruthy()
    // December has not finished: there is nothing left to close.
    expect(screen.queryByRole('button', { name: 'Cerrar mes' })).toBeNull()

    await user.click(screen.getByRole('button', { name: 'Reabrir mes' }))
    const dialog = within(screen.getByRole('dialog'))
    await user.selectOptions(dialog.getByLabelText(/Mes/), '2026-10')
    expect(dialog.getByText(/desde octubre de 2026 hasta noviembre de 2026.*30\/09\/2026/)).toBeTruthy()
    await user.click(dialog.getByRole('button', { name: 'Reabrir octubre de 2026' }))
    expect(await dialog.findByText('Debe tener al menos 5 caracteres')).toBeTruthy()
    await user.type(dialog.getByLabelText(/Motivo/), 'Faltó una compra')
    await user.click(dialog.getByRole('button', { name: 'Reabrir octubre de 2026' }))

    expect(await screen.findByRole('heading', { name: 'Libros cerrados hasta el 30/09/2026' })).toBeTruthy()
    const history = within(screen.getByRole('table', { name: 'Historial de cierres' }))
    expect(history.getByText('Faltó una compra')).toBeTruthy()
    expect(history.getAllByRole('row')).toHaveLength(3)
  })

  it('if someone else gets there first, it says so without closing the dialog', async () => {
    const user = setup()
    await screen.findByRole('heading', { name: NOTHING_CLOSED })
    server.use(http.post(apiUrl('/companies/1/month-closing/close'), () => maskedConflict(), { once: true }))
    await closeNovember(user)
    expect(await within(screen.getByRole('dialog')).findByText(STATE_CHANGED)).toBeTruthy()
  })

  it('the accountant closes and does not reopen; someone who only views does neither', async () => {
    const user = setup([...VIEW, 'MONTHS_CLOSE'])
    await closeNovember(user)
    await screen.findByRole('heading', { name: 'Libros cerrados hasta el 30/11/2026' })
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(screen.queryByRole('button', { name: 'Reabrir mes' })).toBeNull()
  })

  it('without closing permissions only the status is visible', async () => {
    setup(VIEW)
    await screen.findByRole('heading', { name: NOTHING_CLOSED })
    expect(screen.queryByRole('button', { name: 'Cerrar mes' })).toBeNull()
  })
})

describe('months offered', () => {
  const createClosing = (closedThrough: string | null): MonthClosing => ({ companyId: 1, closedThrough, lastClosableMonth: '2026-11', events: [] })

  it('close: the finished ones still open; reopen: the closed ones', () => {
    expect(closableMonths(createClosing('2026-08-31'))).toEqual(['2026-11', '2026-10', '2026-09'])
    expect(closableMonths(createClosing('2026-11-30'))).toEqual([])
    expect(closableMonths(createClosing(null))).toHaveLength(24)
    expect(reopenableMonths(createClosing(null))).toEqual([])
    expect(reopenableMonths(createClosing('2026-02-28')).slice(0, 3)).toEqual(['2026-02', '2026-01', '2025-12'])
  })

  it('end of month and name', () => {
    expect([endOfMonth('2028-02'), endOfMonth('2026-12')]).toEqual(['2028-02-29', '2026-12-31'])
    expect(monthLabel('2027-01')).toBe('enero de 2027')
  })
})
