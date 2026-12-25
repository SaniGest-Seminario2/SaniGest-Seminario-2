import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ReportsAccess = {
  /** El flag está activo y la membresía tiene `REPORTS_READ` y `FINANCE_READ`. */
  canRead: boolean
  /** "Exportar CSV": `REPORTS_EXPORT`. */
  canExport: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a los reportes financieros. Los dos permisos los tienen los mismos roles (OWNER,
 * ADMIN, ACCOUNTANT y VIEWER): el estado de resultados usa datos de ambos módulos. Solo oculta: el servidor autoriza.
 */
export function useReportsAccess(): ReportsAccess {
  const reports = usePermission('REPORTS_READ')
  const finance = usePermission('FINANCE_READ')
  const exportReports = usePermission('REPORTS_EXPORT')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.reports && reports && finance
  return { canRead, canExport: canRead && exportReports, isLoading }
}
