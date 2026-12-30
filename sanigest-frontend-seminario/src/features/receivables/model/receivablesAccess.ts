import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ReceivablesAccess = {
  /** The flag is active and the membership has `RECEIVABLES_READ`. */
  canRead: boolean
  /** Can see the collection history (`PAYMENTS_READ`). */
  canReadPayments: boolean
  /** Can record collections (`PAYMENTS_CREATE`: OWNER, ADMIN, CASHIER and SELLER). */
  canCollect: boolean
  /** Can delete opening balances (`RECEIVABLES_MANAGE`: OWNER, ADMIN and ACCOUNTANT). */
  canManage: boolean
  /** Can import them: reading the customers is also needed (`CUSTOMERS_READ`). */
  canImport: boolean
  /** Can send payment reminders: the email is in the customer's record (`CUSTOMERS_READ`). The server checks the plan. */
  canRemind: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to accounts receivable (company-service's `CompanyRolePermissions`):
 * `RECEIVABLES_READ` (all the roles with access to sales), `PAYMENTS_READ` and `PAYMENTS_CREATE` (OWNER,
 * ADMIN, CASHIER and SELLER; BILLER and ACCOUNTANT see but do not collect) and `RECEIVABLES_MANAGE` (opening
 * balances and reminders). It only hides: the server
 * authorizes each operation.
 */
export function useReceivablesAccess(): ReceivablesAccess {
  const read = usePermission('RECEIVABLES_READ')
  const payments = usePermission('PAYMENTS_READ')
  const collect = usePermission('PAYMENTS_CREATE')
  const manage = usePermission('RECEIVABLES_MANAGE')
  const customers = usePermission('CUSTOMERS_READ')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.receivables && read
  const canManage = canRead && manage
  return {
    canRead, canReadPayments: canRead && payments, canCollect: canRead && collect, canManage, canImport: canManage && customers,
    canRemind: canManage && customers, isLoading,
  }
}
