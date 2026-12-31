import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ReportsAccess = {
  /** The flag is active and the membership has `REPORTS_READ` and `FINANCE_READ`. */
  canRead: boolean
  /** The 606: also `PURCHASES_READ` and `EXPENSES_READ`. Like the other DGII formats, only in Dominican companies (`DGII_MODULES`). */
  canRead606: boolean
  /** The 607 and the 608: also `INVOICES_READ` and `PAYMENTS_READ`. */
  canReadSalesFormats: boolean
  /** The IT-1: the permissions of the 606 and of the 607. */
  canReadIt1: boolean
  /** "Exportar CSV", the DGII's TXT files and saving the IT-1 draft: `REPORTS_EXPORT`. */
  canExport: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to the financial reports. The same roles have both permissions (OWNER, ADMIN,
 * ACCOUNTANT and VIEWER): the income statement uses data from both modules. It only hides: the server authorizes.
 */
export function useReportsAccess(): ReportsAccess {
  const reports = usePermission('REPORTS_READ')
  const finance = usePermission('FINANCE_READ')
  const purchases = usePermission('PURCHASES_READ')
  const expenses = usePermission('EXPENSES_READ')
  const invoices = usePermission('INVOICES_READ')
  const payments = usePermission('PAYMENTS_READ')
  const exportReports = usePermission('REPORTS_EXPORT')
  const dgii = usePermission('DGII_MODULES')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.reports && reports && finance
  const canRead606 = canRead && dgii && purchases && expenses
  const canReadSalesFormats = canRead && dgii && invoices && payments
  return {
    canRead, canRead606, canReadSalesFormats, canReadIt1: canRead606 && canReadSalesFormats,
    canExport: canRead && exportReports, isLoading,
  }
}
