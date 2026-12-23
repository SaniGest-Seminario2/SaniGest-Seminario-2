import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useReceivablesAccess } from './model/receivablesAccess'

/**
 * Rutas de cuentas por cobrar: detrás de VITE_FEATURE_RECEIVABLES (apagado responde "Página no encontrada") y de
 * `RECEIVABLES_READ`. El backend volverá a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function ReceivablesGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useReceivablesAccess()
  if (!featureFlags.receivables) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
