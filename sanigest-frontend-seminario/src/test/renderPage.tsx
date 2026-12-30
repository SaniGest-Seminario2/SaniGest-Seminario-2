import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'

/**
 * Mounts a page with a logged-in session and a memory router. `/` and the other routes are markers, to be able
 * to check where the page navigates to without mounting the whole startup.
 */
export function renderPage(path: string, element: ReactElement) {
  const store = makeStore()
  store.dispatch(tokenReceived('token'))
  const router = createMemoryRouter(
    [
      { path, element },
      { path: '*', element: <p>Destino</p> },
    ],
    { initialEntries: [path] },
  )
  const view = render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { store, router, ...view }
}
