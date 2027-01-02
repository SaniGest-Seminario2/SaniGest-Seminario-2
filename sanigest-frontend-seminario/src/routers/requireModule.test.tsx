// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { APP_MODULES } from '@/layouts/modules'
import { useCanSee } from '@/layouts/useCanSee'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { tokenReceived } from '@/store/slices/authSlice'
import { makeStore } from '@/store/store'
import { apiUrl, ok, server } from '@/test/server'
import { RequireModule } from './routeGuards'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  for (const flag of ['INVOICES', 'PRODUCTS']) vi.stubEnv(`VITE_FEATURE_${flag}`, 'true')
})
afterEach(() => { cleanup(); server.resetHandlers(); vi.unstubAllEnvs() })
afterAll(() => server.close())

const PERMISSIONS = ['INVOICES_READ', 'INVOICES_CREATE', 'CUSTOMERS_READ', 'PRODUCTS_READ', 'INVENTORY_READ', 'INVENTORY_MANAGE']

function MenuItem({ to }: { to: string }) {
  return useCanSee(APP_MODULES.find((module) => module.to === to)!) ? <p>{to}</p> : null
}

function openScreen(disabledModules?: string[]) {
  server.use(http.get(apiUrl('/companies/1/permissions/me'), () =>
    ok({ companyId: 1, membershipId: 'm', role: 'OWNER', permissions: PERMISSIONS, readOnly: false, disabledModules })))
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const menu = ['/pos', '/invoices', '/inventory', '/inventory/transfers', '/inventory/warehouses'].map((to) => <MenuItem key={to} to={to} />)
  const router = createMemoryRouter([
    { path: '/', element: menu },
    { element: <RequireModule module="POS" />, children: [{ path: '/pos', element: <p>Caja rápida</p> }] },
  ], { initialEntries: ['/'] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

it('a module that is off leaves the menu and its address says so', async () => {
  const router = openScreen(['POS', 'WAREHOUSES'])
  expect(await screen.findByText('/invoices')).toBeTruthy()
  expect(screen.getByText('/inventory')).toBeTruthy()
  for (const to of ['/pos', '/inventory/transfers', '/inventory/warehouses']) expect(screen.queryByText(to)).toBeNull()
  await router.navigate('/pos')
  expect(await screen.findByRole('heading', { name: 'Módulo desactivado' })).toBeTruthy()
  expect(screen.queryByText('Caja rápida')).toBeNull()
})

it.each([[[]], [undefined]])('with nothing turned off (%s) everything is there', async (disabledModules) => {
  const router = openScreen(disabledModules)
  for (const to of ['/pos', '/inventory/transfers', '/inventory/warehouses']) expect(await screen.findByText(to)).toBeTruthy()
  await router.navigate('/pos')
  expect(await screen.findByText('Caja rápida')).toBeTruthy()
})
