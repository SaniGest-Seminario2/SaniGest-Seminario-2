import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useMovementsAccess } from '@/hooks/access/movementsAccess'

/**
 * Income and expenses route: behind VITE_FEATURE_MOVEMENTS (off, it answers "Página no encontrada") and
 * `FINANCE_READ` (without it, "Sin acceso"). The backend will authorize again; this only avoids showing what
 * would fail.
 */
export function MovementsGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useMovementsAccess()
  if (!featureFlags.movements) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
