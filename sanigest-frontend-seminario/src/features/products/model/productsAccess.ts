import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ProductsAccess = {
  /** El flag está activo y la membresía tiene `PRODUCTS_READ`. */
  canRead: boolean
  /** El flag está activo y la membresía tiene `PRODUCTS_CREATE`. */
  canCreate: boolean
  /** El flag está activo y la membresía tiene `PRODUCTS_UPDATE`. */
  canUpdate: boolean
  /** Además de leer, tiene `PRODUCTS_COST_READ`: costo, beneficio, margen y valor de las existencias. */
  canSeeCosts: boolean
  /** Además de leer, tiene `INVENTORY_READ`: historial de existencias. */
  canSeeHistory: boolean
  /** Además de leer, tiene `INVENTORY_MANAGE` (OWNER, ADMIN y PURCHASING_MANAGER): ajustes y conteo físico. */
  canAdjustStock: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a productos y servicios (Company Service: `PRODUCTS_READ` lo tienen todos los roles;
 * `PRODUCTS_CREATE` y `PRODUCTS_UPDATE`, OWNER, ADMIN y PURCHASING_MANAGER; `PRODUCTS_COST_READ`, todos menos BILLER,
 * CASHIER y SELLER). Solo oculta: el backend autoriza cada operación y omite los costos.
 */
export function useProductsAccess(): ProductsAccess {
  const canReadProducts = usePermission('PRODUCTS_READ')
  const canCreateProducts = usePermission('PRODUCTS_CREATE')
  const canUpdateProducts = usePermission('PRODUCTS_UPDATE')
  const canReadCosts = usePermission('PRODUCTS_COST_READ')
  const canReadInventory = usePermission('INVENTORY_READ')
  const canManageInventory = usePermission('INVENTORY_MANAGE')
  const { isLoading } = useActivePermissions()
  return {
    canRead: featureFlags.products && canReadProducts,
    canCreate: featureFlags.products && canCreateProducts,
    canUpdate: featureFlags.products && canUpdateProducts,
    canSeeCosts: featureFlags.products && canReadProducts && canReadCosts,
    canSeeHistory: featureFlags.products && canReadProducts && canReadInventory,
    canAdjustStock: featureFlags.products && canReadProducts && canManageInventory,
    isLoading,
  }
}
