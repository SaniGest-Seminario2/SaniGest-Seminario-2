import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CustomersAccess = {
  /** VITE_FEATURE_CUSTOMERS is active and the membership has `CUSTOMERS_READ` (list and record). */
  canRead: boolean
  /** The membership has `CUSTOMERS_CREATE`. The creation has had a backend from the start: it does not depend on any flag. */
  canCreate: boolean
  /** The flag is active and the membership has `CUSTOMERS_UPDATE`, which is kept with an expired subscription. */
  canUpdate: boolean
  /** Indicators of the list (`GET /customers/summary`): the backend does not have them yet, only with the mock. */
  showSummary: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to customers. customer-service requires `CUSTOMERS_READ` for the list and the
 * record and `CUSTOMERS_CREATE` for the creation; `CUSTOMERS_UPDATE` is held by the same roles as `CUSTOMERS_CREATE`.
 * It only hides: the backend authorizes each operation again.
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
