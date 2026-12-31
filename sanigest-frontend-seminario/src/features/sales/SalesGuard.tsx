import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/shared/components/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useSalesAccess } from '@/features/access/salesAccess'

/**
 * Sales route: behind VITE_FEATURE_SALES (off, it answers "Página no encontrada") and `SALES_READ` (without it,
 * "Sin acceso"). The backend will authorize again; this only avoids showing what would fail.
 */
export function SalesGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useSalesAccess()
  if (!featureFlags.sales) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
