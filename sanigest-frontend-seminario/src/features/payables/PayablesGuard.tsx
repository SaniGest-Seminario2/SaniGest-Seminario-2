import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { usePayablesAccess } from './model/payablesAccess'

/**
 * Rutas de cuentas por pagar: detrás de VITE_FEATURE_PAYABLES (apagado responde "Página no encontrada") y de
 * `PAYABLES_READ`. El backend volverá a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function PayablesGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = usePayablesAccess()
  if (!featureFlags.payables) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
