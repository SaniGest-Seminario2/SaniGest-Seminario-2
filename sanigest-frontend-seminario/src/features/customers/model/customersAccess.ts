import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CustomersAccess = {
  /** El flag está activo y la membresía tiene `CUSTOMERS_READ`. */
  canRead: boolean
  /** La membresía tiene `CUSTOMERS_CREATE`. El alta ya tiene backend: no depende del flag. */
  canCreate: boolean
  /** El flag está activo y la membresía tiene `CUSTOMERS_UPDATE`. */
  canUpdate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a clientes (Company Service ya define los tres permisos; `CUSTOMERS_UPDATE` lo
 * tienen los mismos roles que `CUSTOMERS_CREATE`). Solo oculta: el backend vuelve a autorizar cada operación.
 * TODO: confirmar que el listado, la ficha y el `PUT` exigen estos permisos cuando customer-service los implemente.
 */
export function useCustomersAccess(): CustomersAccess {
  const canReadCustomers = usePermission('CUSTOMERS_READ')
  const canCreate = usePermission('CUSTOMERS_CREATE')
  const canUpdateCustomers = usePermission('CUSTOMERS_UPDATE')
  const { isLoading } = useActivePermissions()
  return {
    canRead: featureFlags.customers && canReadCustomers,
    canCreate,
    canUpdate: featureFlags.customers && canUpdateCustomers,
    isLoading,
  }
}
