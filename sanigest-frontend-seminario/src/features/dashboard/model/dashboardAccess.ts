import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type DashboardAccess = {
  /** The flag is active and the membership has `REPORTS_READ`. */
  canRead: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to the dashboard: `REPORTS_READ` is held by OWNER, ADMIN, ACCOUNTANT
 * and VIEWER.
 * It only hides: analytics-service authorizes again with company-service.
 */
export function useDashboardAccess(): DashboardAccess {
  const read = usePermission('REPORTS_READ')
  const { isLoading } = useActivePermissions()
  return { canRead: featureFlags.dashboard && read, isLoading }
}
