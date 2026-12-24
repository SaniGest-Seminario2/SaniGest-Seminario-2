import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type DashboardAccess = {
  /** El flag está activo y la membresía tiene `REPORTS_READ`. */
  canRead: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso al dashboard: `REPORTS_READ` lo tienen OWNER, ADMIN, ACCOUNTANT y VIEWER.
 * Solo oculta: analytics-service vuelve a autorizar con company-service.
 */
export function useDashboardAccess(): DashboardAccess {
  const read = usePermission('REPORTS_READ')
  const { isLoading } = useActivePermissions()
  return { canRead: featureFlags.dashboard && read, isLoading }
}
