import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ProductsAccess = {
  /** El flag está activo y la membresía tiene `PRODUCTS_READ`. */
  canRead: boolean
  /** El flag está activo y la membresía tiene `PRODUCTS_CREATE`. */
  canCreate: boolean
  /** El flag está activo y la membresía tiene `PRODUCTS_UPDATE`. */
  canUpdate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a productos y servicios (Company Service: `PRODUCTS_READ` lo tienen todos los roles;
 * `PRODUCTS_CREATE` y `PRODUCTS_UPDATE`, OWNER, ADMIN y PURCHASING_MANAGER). Solo oculta: el backend autoriza cada
 * operación.
 */
export function useProductsAccess(): ProductsAccess {
  const canReadProducts = usePermission('PRODUCTS_READ')
  const canCreateProducts = usePermission('PRODUCTS_CREATE')
  const canUpdateProducts = usePermission('PRODUCTS_UPDATE')
  const { isLoading } = useActivePermissions()
  return {
    canRead: featureFlags.products && canReadProducts,
    canCreate: featureFlags.products && canCreateProducts,
    canUpdate: featureFlags.products && canUpdateProducts,
    isLoading,
  }
}
