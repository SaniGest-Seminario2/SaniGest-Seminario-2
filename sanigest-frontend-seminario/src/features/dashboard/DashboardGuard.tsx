import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useDashboardAccess } from './model/dashboardAccess'

/** Ruta del dashboard: detrás de VITE_FEATURE_DASHBOARD ("Página no encontrada") y de `REPORTS_READ` ("Sin acceso"). */
export function DashboardGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useDashboardAccess()
  if (!featureFlags.dashboard) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
