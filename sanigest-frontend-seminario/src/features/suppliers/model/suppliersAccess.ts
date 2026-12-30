import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type SuppliersAccess = {
  /** The flag is active and the membership has `SUPPLIERS_READ`. */
  canRead: boolean
  /** The flag is active and the membership has `SUPPLIERS_CREATE`. */
  canCreate: boolean
  /** The flag is active and the membership has `SUPPLIERS_UPDATE`. */
  canUpdate: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to suppliers (Company Service: OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT and
 * VIEWER have `SUPPLIERS_READ`; the first three, `SUPPLIERS_CREATE` and `SUPPLIERS_UPDATE`). It only hides:
 * purchasing-service authorizes each operation again.
 */
export function useSuppliersAccess(): SuppliersAccess {
  const canReadSuppliers = usePermission('SUPPLIERS_READ')
  const canCreateSuppliers = usePermission('SUPPLIERS_CREATE')
  const canUpdateSuppliers = usePermission('SUPPLIERS_UPDATE')
  const { isLoading } = useActivePermissions()
  return {
    canRead: featureFlags.suppliers && canReadSuppliers,
    canCreate: featureFlags.suppliers && canCreateSuppliers,
    canUpdate: featureFlags.suppliers && canUpdateSuppliers,
    isLoading,
  }
}
