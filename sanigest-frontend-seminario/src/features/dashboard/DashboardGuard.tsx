import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/shared/components/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useDashboardAccess } from '@/features/access/dashboardAccess'

/** Dashboard route: behind VITE_FEATURE_DASHBOARD ("Página no encontrada") and `REPORTS_READ` ("Sin acceso"). */
export function DashboardGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useDashboardAccess()
  if (!featureFlags.dashboard) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
