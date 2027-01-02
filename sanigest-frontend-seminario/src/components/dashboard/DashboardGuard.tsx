import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useDashboardAccess } from '@/hooks/access/dashboardAccess'

/** Dashboard route: behind VITE_FEATURE_DASHBOARD ("Página no encontrada") and `REPORTS_READ` ("Sin acceso"). */
export function DashboardGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useDashboardAccess()
  if (!featureFlags.dashboard) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
