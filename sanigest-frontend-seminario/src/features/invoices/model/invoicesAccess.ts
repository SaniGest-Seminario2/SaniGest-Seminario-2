import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type InvoicesAccess = {
  /** El flag está activo y la membresía tiene `INVOICES_READ`. */
  canRead: boolean
  /** Puede crear facturas: `INVOICES_CREATE` más `CUSTOMERS_READ` (elegir el cliente) y `PRODUCTS_READ` (líneas). */
  canCreate: boolean
  /** Puede editar borradores. Company Service no tiene `INVOICES_UPDATE`: se exige lo mismo que para crear. */
  canUpdate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a facturación. Permisos de Company Service (`CompanyPermission`):
 * `INVOICES_READ` (todos los roles de lectura), `INVOICES_CREATE` (OWNER, ADMIN y BILLER) e `INVOICES_CANCEL`, que
 * será de la anulación. Solo oculta: el futuro servicio de facturas autorizará cada operación.
 */
export function useInvoicesAccess(): InvoicesAccess {
  const read = usePermission('INVOICES_READ')
  const create = usePermission('INVOICES_CREATE')
  const customers = usePermission('CUSTOMERS_READ')
  const products = usePermission('PRODUCTS_READ')
  const { isLoading } = useActivePermissions()
  const canWrite = featureFlags.invoices && create && customers && products
  return { canRead: featureFlags.invoices && read, canCreate: canWrite, canUpdate: canWrite, isLoading }
}
