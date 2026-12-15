import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'

/**
 * Monta una página con sesión iniciada y un router de memoria. `/` y las demás rutas son marcadores, para poder
 * comprobar a dónde navega la página sin montar el arranque completo.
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
