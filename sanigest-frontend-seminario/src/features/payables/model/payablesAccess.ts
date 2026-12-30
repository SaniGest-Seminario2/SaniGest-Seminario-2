import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { PURCHASE_TYPES, type PurchaseType } from '@/features/purchases/model/types'
import { featureFlags } from '@/shared/config/env'

export type PayablesAccess = {
  /** The flag is active and the membership has `PAYABLES_READ` (screen, indicators and history). */
  canRead: boolean
  /** Can record payments and import opening balances (`PAYABLES_MANAGE`: OWNER, ADMIN and ACCOUNTANT, proposed). */
  canPay: boolean
  /** Types they can read: purchases and assets with `PURCHASES_READ`; expenses with `EXPENSES_READ`. */
  readableTypes: readonly PurchaseType[]
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/** The permission required to read (and link) a record of that type, same as the purchase list. */
export const readPermissionOf = (type: PurchaseType) => (type === 'EXPENSE' ? 'EXPENSES_READ' : 'PURCHASES_READ')

/**
 * Only place that decides the access to accounts payable: `PAYABLES_READ` (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT
 * and VIEWER) and `PAYABLES_MANAGE` to pay. The backend also filters the rows by type with `PURCHASES_READ` or
 * `EXPENSES_READ`: the "Tipo" filter only offers the ones that can be read. It only hides: the server authorizes.
 */
export function usePayablesAccess(): PayablesAccess {
  const read = usePermission('PAYABLES_READ')
  const manage = usePermission('PAYABLES_MANAGE')
  const purchases = usePermission('PURCHASES_READ')
  const expenses = usePermission('EXPENSES_READ')
  const { isLoading } = useActivePermissions()
  const canRead = featureFlags.payables && read
  const readableTypes = PURCHASE_TYPES.filter((type) => (type === 'EXPENSE' ? expenses : purchases))
  return { canRead, canPay: canRead && manage, readableTypes, isLoading }
}
