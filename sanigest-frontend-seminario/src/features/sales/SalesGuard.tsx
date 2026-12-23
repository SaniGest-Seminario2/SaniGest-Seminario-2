import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useSalesAccess } from './model/salesAccess'

/**
 * Ruta de ventas: detrás de VITE_FEATURE_SALES (apagado responde "Página no encontrada") y de `SALES_READ` (sin él,
 * "Sin acceso"). El backend volverá a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function SalesGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useSalesAccess()
  if (!featureFlags.sales) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
