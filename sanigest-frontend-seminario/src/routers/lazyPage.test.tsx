// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react'
import { Provider } from 'react-redux'
import { createMemoryRouter, Link, Outlet, RouterProvider } from 'react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { makeStore } from '@/store/store'
import { ErrorBoundary } from '@/components/common/ErrorBoundary'
import { NavigationProgress } from '@/layouts/NavigationProgress'
import { lazyPage } from './lazyPage'
import { AppError, PageError } from './RouteError'
import { reloadOnStaleVersion } from './staleVersion'

function BrokenPage(): never { throw new Error('boom') }

function openRoute(load: () => Promise<{ Next: () => React.ReactNode }>) {
  const router = createMemoryRouter([{
    element: <><NavigationProgress /><nav><Link to="/">Home</Link><Link to="/next">Next</Link></nav><Outlet /></>,
    errorElement: <AppError />,
    children: [{ errorElement: <PageError />, children: [{ index: true, element: <h1>First</h1> }, { path: 'next', lazy: lazyPage(load, 'Next') }] }],
  }])
  render(<Provider store={makeStore()}><RouterProvider router={router} /></Provider>)
  return router
}

beforeEach(() => { vi.spyOn(console, 'error').mockImplementation(() => {}); sessionStorage.clear() })
afterEach(() => vi.restoreAllMocks())

it('keeps the previous screen, with the bar, until the code of the next one arrives', async () => {
  let finishLoading: (code: { Next: () => React.ReactNode }) => void = () => {}
  const router = openRoute(() => new Promise((resolve) => { finishLoading = resolve }))
  expect(screen.queryByRole('progressbar')).toBeNull()
  act(() => { void router.navigate('/next') })
  expect(await screen.findByRole('progressbar')).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'First' })).toBeTruthy()

  await act(async () => finishLoading({ Next: () => <h1>Second</h1> }))
  expect(await screen.findByRole('heading', { name: 'Second' })).toBeTruthy()
  expect(screen.queryByRole('progressbar')).toBeNull()
})

it.each([
  ['fails while rendering', async () => ({ Next: BrokenPage })],
  ['cannot be downloaded', () => Promise.reject(new TypeError('Failed to fetch dynamically imported module'))],
])('a screen that %s leaves the menu, and another one can be opened', async (_case, load) => {
  const router = openRoute(load)
  await act(() => router.navigate('/next'))
  expect(await screen.findByRole('heading', { name: 'Algo salió mal' })).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Recargar página' })).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Home' })).toBeTruthy()

  await act(() => router.navigate('/'))
  expect(screen.getByRole('heading', { name: 'First' })).toBeTruthy()
})

it('a part that fails is replaced and the rest stays', () => {
  render(<><p>Rest</p><ErrorBoundary fallback={<p>Not available</p>}><BrokenPage /></ErrorBoundary></>)
  expect(screen.getByText('Rest')).toBeTruthy()
  expect(screen.getByText('Not available')).toBeTruthy()
})

it('a tab with the previous version is reloaded once', () => {
  const reload = vi.fn()
  reloadOnStaleVersion(reload)
  window.dispatchEvent(new Event('vite:preloadError'))
  window.dispatchEvent(new Event('vite:preloadError'))
  expect(reload).toHaveBeenCalledTimes(1)
})
