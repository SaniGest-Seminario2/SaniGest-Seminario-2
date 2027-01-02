import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Provider } from 'react-redux'
import { RouterProvider } from 'react-router'
import './styles/global.css'
import { createAppRouter } from '@/routers/router'
import { reloadOnStaleVersion } from '@/routers/staleVersion'
import { store } from '@/store/store'
import { captureReturnPath } from '@/services/auth/returnPath'
import { shareCompanyOnFocus } from '@/services/company/lastCompany'
import { ACCEPT_PATH, capturePendingInvitation } from '@/services/invitations/pendingInvitation'
import { locale } from './shared/i18n'

// Before starting Keycloak (SessionGate does it on mount): the login always returns to `/` and would lose the link.
capturePendingInvitation()
captureReturnPath(ACCEPT_PATH)
shareCompanyOnFocus()
reloadOnStaleVersion()

/**
 * The mocks are loaded before the first request and only in development. The condition reads
 * `import.meta.env` directly (not a getter) so that Vite resolves it in the build and removes `src/mocks`
 * from the bundle.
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
