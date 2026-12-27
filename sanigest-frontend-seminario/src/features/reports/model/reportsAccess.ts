import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ReportsAccess = {
  /** El flag está activo y la membresía tiene `REPORTS_READ` y `FINANCE_READ`. */
  canRead: boolean
  /** El 606: también `PURCHASES_READ` y `EXPENSES_READ`. */
  canRead606: boolean
  /** El 607 y el 608: también `INVOICES_READ` y `PAYMENTS_READ`. */
  canReadSalesFormats: boolean
  /** El IT-1: los permisos del 606 y del 607. */
  canReadIt1: boolean
  /** "Exportar CSV", los TXT de la DGII y guardar el borrador del IT-1: `REPORTS_EXPORT`. */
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
  const purchases = usePermission('PURCHASES_READ')
  const expenses = usePermission('EXPENSES_READ')
  const invoices = usePermission('INVOICES_READ')
  const payments = usePermission('PAYMENTS_READ')
  const exportReports = usePermission('REPORTS_EXPORT')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.reports && reports && finance
  const canRead606 = canRead && purchases && expenses
  const canReadSalesFormats = canRead && invoices && payments
  return {
    canRead, canRead606, canReadSalesFormats, canReadIt1: canRead606 && canReadSalesFormats,
    canExport: canRead && exportReports, isLoading,
  }
}
