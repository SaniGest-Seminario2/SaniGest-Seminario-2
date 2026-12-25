import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type SuppliersAccess = {
  /** El flag está activo y la membresía tiene `SUPPLIERS_READ`. */
  canRead: boolean
  /** El flag está activo y la membresía tiene `SUPPLIERS_CREATE`. */
  canCreate: boolean
  /** El flag está activo y la membresía tiene `SUPPLIERS_UPDATE`. */
  canUpdate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a proveedores (Company Service: `SUPPLIERS_READ` lo tienen OWNER, ADMIN,
 * PURCHASING_MANAGER, ACCOUNTANT y VIEWER; `SUPPLIERS_CREATE` y `SUPPLIERS_UPDATE`, los tres primeros). Solo oculta:
 * purchasing-service vuelve a autorizar cada operación.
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
