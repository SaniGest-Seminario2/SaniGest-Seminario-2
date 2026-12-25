import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { featureFlags } from '@/shared/config/env'

export type SalesAccess = {
  /** El flag está activo y la membresía tiene `SALES_READ`. */
  canRead: boolean
  /**
   * "Ver detalle" abre la ficha de la factura: `INVOICES_READ` (con Facturación activa) y sin el mock, cuyas facturas
   * `FAC-9xxxxx` no existen en billing-service. Si no, el detalle es el panel en línea.
   */
  canOpenInvoice: boolean
  /** "Exportar CSV": `REPORTS_EXPORT` (OWNER, ADMIN y ACCOUNTANT). VIEWER y BILLER consultan, pero no descargan. */
  canExport: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a ventas (`CompanyRolePermissions` de company-service): `SALES_READ` lo tienen
 * OWNER, ADMIN, BILLER, ACCOUNTANT y VIEWER; CASHIER y PURCHASING_MANAGER no. Solo oculta: el servidor autoriza.
 */
export function useSalesAccess(): SalesAccess {
  const read = usePermission('SALES_READ')
  const exportReports = usePermission('REPORTS_EXPORT')
  const { canRead: canReadInvoices } = useInvoicesAccess()
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.sales && read
  return { canRead, canOpenInvoice: canRead && canReadInvoices && !featureFlags.mockSales, canExport: canRead && exportReports, isLoading }
}
