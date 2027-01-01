// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createCashHandlers, resetCashMock } from '@/mocks/cash'
import { createReceivablesHandlers } from '@/mocks/receivables'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'

// The language is set when the modules load: it is chosen before the `import`s.
vi.hoisted(() => {
  vi.stubEnv('VITE_FEATURE_ENGLISH', 'true')
  localStorage.setItem('sanigest.language', 'en-US')
})

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { server.resetHandlers(); resetCashMock() })
afterAll(() => { server.close(); vi.unstubAllEnvs(); localStorage.clear() })

it('opens the register in English, without Spanish register texts', async () => {
  vi.stubEnv('VITE_FEATURE_CASH', 'true')
  vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
  server.use(
    permissionsHandler({ 1: ['PAYMENTS_READ', 'PAYMENTS_CREATE', 'RECEIVABLES_READ'] }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([])),
    ...createCashHandlers({ latencyMs: 0 }),
    ...createReceivablesHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: ['/cash?page=1'] })} /></Provider>)
  const user = userEvent.setup()

  expect(await screen.findByRole('heading', { level: 1, name: 'Cash register' })).toBeTruthy()
  await screen.findByText('FAC-900001')
  // The menu and the header too.
  const menu = screen.getByRole('complementary', { name: 'Main menu' })
  expect(within(menu).getByRole('link', { name: 'Cash register' })).toBeTruthy()
  expect(within(menu).getByRole('button', { name: 'Collect' })).toBeTruthy()
  expect(document.title).toBe('Cash register · SaniGest')
  expect(screen.getAllByRole('columnheader').map((th) => th.textContent)).toEqual(['Invoice', 'Customer', 'Total', 'Balance due', 'Action'])
  await user.click(await screen.findByRole('button', { name: 'Open register' }))
  const dialog = screen.getByRole('dialog', { name: 'Open register' })
  await user.click(within(dialog).getByRole('button', { name: 'Confirm' }))
  expect(within(dialog).getByText('Enter the opening float')).toBeTruthy()
  await user.type(within(dialog).getByLabelText(/^Cash/), '500')
  await user.click(within(dialog).getByRole('button', { name: 'Confirm' }))
  await waitFor(() => expect(screen.getByText(/^Register open · CAJ-\d+ since .* · Opening float RD\$ 500\.00 · Expires (today|tomorrow) at \d/)).toBeTruthy())
})
