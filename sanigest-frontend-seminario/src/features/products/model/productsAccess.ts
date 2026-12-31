import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ProductsAccess = {
  /** The flag is active and the membership has `PRODUCTS_READ`. */
  canRead: boolean
  /** The flag is active and the membership has `PRODUCTS_CREATE`. */
  canCreate: boolean
  /** The flag is active and the membership has `PRODUCTS_UPDATE`. */
  canUpdate: boolean
  /** Besides reading, it has `PRODUCTS_COST_READ`: cost, profit, margin and stock value. */
  canSeeCosts: boolean
  /** Besides reading, it has `INVENTORY_READ`: stock history, warehouses and stock by warehouse. */
  canSeeHistory: boolean
  /** Besides reading, it has `INVENTORY_MANAGE` (OWNER, ADMIN and PURCHASING_MANAGER): adjustments and physical count. */
  canAdjustStock: boolean
  /** It can adjust the stock and see the costs: it can correct what the stock is worth. */
  canRevalue: boolean
  /** Besides seeing the history, it has `REPORTS_EXPORT`: the Kardex CSV. */
  canExportKardex: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to products and services (Company Service: all the roles have `PRODUCTS_READ`;
 * `PRODUCTS_CREATE` and `PRODUCTS_UPDATE`, OWNER, ADMIN and PURCHASING_MANAGER; `PRODUCTS_COST_READ`, all but BILLER,
 * CASHIER and SELLER). It only hides: the backend authorizes each operation and omits the costs.
 */
export function useProductsAccess(): ProductsAccess {
  const canReadProducts = usePermission('PRODUCTS_READ')
  const canCreateProducts = usePermission('PRODUCTS_CREATE')
  const canUpdateProducts = usePermission('PRODUCTS_UPDATE')
  const canReadCosts = usePermission('PRODUCTS_COST_READ')
  const canReadInventory = usePermission('INVENTORY_READ')
  const canManageInventory = usePermission('INVENTORY_MANAGE')
  const canExport = usePermission('REPORTS_EXPORT')
  const { isLoading } = useActivePermissions()
  return {
    canRead: featureFlags.products && canReadProducts,
    canCreate: featureFlags.products && canCreateProducts,
    canUpdate: featureFlags.products && canUpdateProducts,
    canSeeCosts: featureFlags.products && canReadProducts && canReadCosts,
    canSeeHistory: featureFlags.products && canReadProducts && canReadInventory,
    canAdjustStock: featureFlags.products && canReadProducts && canManageInventory,
    canRevalue: featureFlags.products && canReadProducts && canManageInventory && canReadCosts,
    canExportKardex: featureFlags.products && canReadProducts && canReadInventory && canExport,
    isLoading,
  }
}
