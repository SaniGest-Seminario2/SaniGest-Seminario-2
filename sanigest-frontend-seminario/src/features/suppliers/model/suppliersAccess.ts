import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type SuppliersAccess = {
  /** El flag está activo y la membresía tiene `SUPPLIERS_CREATE`. */
  canCreate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a proveedores (Company Service: OWNER, ADMIN y PURCHASING_MANAGER tienen
 * `SUPPLIERS_CREATE`). Solo oculta: purchasing-service vuelve a autorizar cada alta.
 */
export function useSuppliersAccess(): SuppliersAccess {
  const canCreateSuppliers = usePermission('SUPPLIERS_CREATE')
  const { isLoading } = useActivePermissions()
  return { canCreate: featureFlags.suppliers && canCreateSuppliers, isLoading }
}
