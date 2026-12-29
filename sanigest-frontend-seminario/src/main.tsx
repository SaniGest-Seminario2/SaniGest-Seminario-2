import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Provider } from 'react-redux'
import { RouterProvider } from 'react-router'
import './styles/global.css'
import { createAppRouter } from './app/router'
import { store } from './app/store'
import { capturePendingInvitation } from './features/invitations/pendingInvitation'
import { locale } from './shared/i18n'

// Antes de iniciar Keycloak (lo hace SessionGate al montar): el login vuelve siempre a `/` y perdería el enlace.
capturePendingInvitation()

/**
 * Los mocks se cargan antes de la primera petición y solo en desarrollo. La condición lee `import.meta.env`
 * directamente (no un getter) para que Vite la resuelva en el build y elimine `src/mocks` del bundle.
 */
async function startMocksIfEnabled(): Promise<void> {
  if (import.meta.env.DEV) {
    const { startMocks } = await import('./mocks/browser')
    await startMocks()
  }
}

document.documentElement.lang = locale

void startMocksIfEnabled().finally(() => {
  const router = createAppRouter()
  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <Provider store={store}>
        <RouterProvider router={router} />
      </Provider>
    </StrictMode>,
  )
})
