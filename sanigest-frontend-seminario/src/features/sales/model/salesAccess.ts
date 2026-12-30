import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { featureFlags } from '@/shared/config/env'

export type SalesAccess = {
  /** The flag is active and the membership has `SALES_READ`. */
  canRead: boolean
  /**
   * "Ver detalle" opens the invoice's record: `INVOICES_READ` (with invoicing active) and without the mock, whose
   * `FAC-9xxxxx` invoices do not exist in billing-service. If not, the detail is the inline panel.
   */
  canOpenInvoice: boolean
  /** "Exportar CSV": `REPORTS_EXPORT` (OWNER, ADMIN and ACCOUNTANT). VIEWER and BILLER query, but do not download. */
  canExport: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to sales (company-service's `CompanyRolePermissions`): OWNER, ADMIN, BILLER,
 * ACCOUNTANT and VIEWER have `SALES_READ`; CASHIER and PURCHASING_MANAGER do not. It only hides: the server
 * authorizes.
 */
export function useSalesAccess(): SalesAccess {
  const read = usePermission('SALES_READ')
  const exportReports = usePermission('REPORTS_EXPORT')
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.sales && read
  return { canRead, canOpenInvoice: canRead && canReadInvoices && !featureFlags.mockSales, canExport: canRead && exportReports, isLoading }
}
