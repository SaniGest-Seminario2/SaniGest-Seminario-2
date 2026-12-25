import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useMovementsAccess } from './model/movementsAccess'

/**
 * Ruta de ingresos y egresos: detrás de VITE_FEATURE_MOVEMENTS (apagado responde "Página no encontrada") y de
 * `FINANCE_READ` (sin él, "Sin acceso"). El backend volverá a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function MovementsGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useMovementsAccess()
  if (!featureFlags.movements) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
