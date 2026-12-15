import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Provider } from 'react-redux'
import { RouterProvider } from 'react-router'
import './styles/global.css'
import { createAppRouter } from './app/router'
import { store } from './app/store'
import { capturePendingInvitation } from './features/invitations/pendingInvitation'

// Antes de iniciar Keycloak (lo hace SessionGate al montar): el login vuelve siempre a `/` y perdería el enlace.
capturePendingInvitation()

const router = createAppRouter()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <Provider store={store}>
      <RouterProvider router={router} />
    </Provider>
  </StrictMode>,
)
