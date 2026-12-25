import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CustomersAccess = {
  /** VITE_FEATURE_CUSTOMERS está activo y la membresía tiene `CUSTOMERS_READ` (listado y ficha). */
  canRead: boolean
  /** La membresía tiene `CUSTOMERS_CREATE`. El alta tiene backend desde el principio: no depende de ningún flag. */
  canCreate: boolean
  /** El flag está activo y la membresía tiene `CUSTOMERS_UPDATE`, que se conserva con la suscripción vencida. */
  canUpdate: boolean
  /** Indicadores del listado (`GET /customers/summary`): el backend aún no los tiene, solo con el mock. */
  showSummary: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a clientes. customer-service exige `CUSTOMERS_READ` para el listado y la ficha y
 * `CUSTOMERS_CREATE` para el alta; `CUSTOMERS_UPDATE` lo tienen los mismos roles que `CUSTOMERS_CREATE`. Solo oculta:
 * el backend vuelve a autorizar cada operación.
 */
export function useCustomersAccess(): CustomersAccess {
  const canReadCustomers = usePermission('CUSTOMERS_READ')
  const canCreate = usePermission('CUSTOMERS_CREATE')
  const canUpdateCustomers = usePermission('CUSTOMERS_UPDATE')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.customers && canReadCustomers
  return {
    canRead,
    canCreate,
    canUpdate: featureFlags.customers && canUpdateCustomers,
    showSummary: canRead && featureFlags.mockCustomers,
    isLoading,
  }
}
