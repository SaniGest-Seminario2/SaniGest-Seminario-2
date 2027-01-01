// @vitest-environment jsdom
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { maskedConflict } from '@/mocks/mockSupport'
import { createTaxFilingHandlers } from '@/mocks/taxFilings'
import { apiUrl, permissionsHandler, server } from '@/test/server'
import { UNDO_FILED, FILING_CHANGED, MARK_FILED } from '@/constants/reports'
import { FilingPanel } from '@/components/reports/FilingPanel'

const READ = ['REPORTS_READ', 'FINANCE_READ']

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-12-16T15:00:00Z'))
  vi.stubEnv('VITE_FEATURE_REPORTS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})
afterAll(() => server.close())

function setup(permissions = [...READ, 'REPORTS_EXPORT']) {
  server.use(permissionsHandler({ 1: permissions }), ...createTaxFilingHandlers({ latencyMs: 0 }))
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><FilingPanel companyId={1} month="2026-11" form="606" /></Provider>)
  return userEvent.setup()
}

const markFiled = async (user: ReturnType<typeof userEvent.setup>) => {
  await user.click(await screen.findByRole('button', { name: MARK_FILED }))
  await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Guardar' }))
}

describe('filed with the DGII', () => {
  it('is marked, unmarked and stays in the history', async () => {
    const user = setup()
    expect(await screen.findByRole('heading', { name: 'Sin presentar: venció el 15/12/2026' })).toBeTruthy()
    await markFiled(user)
    expect(await screen.findByRole('heading', { name: 'Presentado el 16/12/2026' })).toBeTruthy()
    expect(screen.getByText('Lo marcó Usuario de prueba.')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: UNDO_FILED }))
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: UNDO_FILED }))
    expect(await screen.findByRole('heading', { name: 'Sin presentar: venció el 15/12/2026' })).toBeTruthy()
    const history = within(screen.getByRole('table', { name: 'Historial del 606', hidden: true }))
    expect(history.getByText('Marca quitada')).toBeTruthy()
    expect(history.getByText('Presentado el 16/12/2026')).toBeTruthy()
  })

  it('if someone else gets there first, it says so', async () => {
    const user = setup()
    server.use(http.post(apiUrl('/companies/1/tax-filings/mark'), () => maskedConflict()))
    await markFiled(user)
    expect(await screen.findByText(FILING_CHANGED)).toBeTruthy()
  })

  it('without REPORTS_EXPORT it is visible, but cannot be marked', async () => {
    setup(READ)
    expect(await screen.findByRole('heading', { name: /Sin presentar/ })).toBeTruthy()
    expect(screen.queryByRole('button', { name: MARK_FILED })).toBeNull()
  })
})
