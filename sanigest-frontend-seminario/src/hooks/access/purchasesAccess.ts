import { useActivePermissions, usePermission } from '@/hooks/company/usePermission'
import { featureFlags } from '@/shared/config/env'
import { PURCHASE_TYPES, type PurchaseType } from '@/types/documents'

export type PurchasesAccess = {
  /** Types the membership can see, create and edit (empty if the flag is off). */
  readableTypes: readonly PurchaseType[]
  creatableTypes: readonly PurchaseType[]
  updatableTypes: readonly PurchaseType[]
  /** Can see, create or edit at least one type. */
  canRead: boolean
  /** Electronic invoices received from suppliers, through the DGII: `PURCHASES_READ` and `DGII_MODULES`. */
  canReadReceived: boolean
  canCreate: boolean
  canUpdate: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to purchases and expenses. Same as the backend (docs/purchase-api.md): purchases
 * and assets use `PURCHASES_*`; expenses, `EXPENSES_*`. It only hides: purchasing-service authorizes each operation.
 */
export function usePurchasesAccess(): PurchasesAccess {
  const purchases = {
    read: usePermission('PURCHASES_READ'), create: usePermission('PURCHASES_CREATE'), update: usePermission('PURCHASES_UPDATE'),
  }
  const expenses = {
    read: usePermission('EXPENSES_READ'), create: usePermission('EXPENSES_CREATE'), update: usePermission('EXPENSES_UPDATE'),
  }
  // A purchase reads each product in Catalog Service: without PRODUCTS_READ it can be neither created nor edited.
  const products = usePermission('PRODUCTS_READ')
  const dgii = usePermission('DGII_MODULES')
  const { isLoading } = useActivePermissions()
  const purchaseTypesFor = (action: 'read' | 'create' | 'update') => (featureFlags.purchases
    ? PURCHASE_TYPES.filter((type) => (type === 'EXPENSE' ? expenses : purchases)[action]
      && (type !== 'PURCHASE' || action === 'read' || products))
    : [])
  const readableTypes = purchaseTypesFor('read')
  const creatableTypes = purchaseTypesFor('create')
  const updatableTypes = purchaseTypesFor('update')
  return {
    readableTypes, creatableTypes, updatableTypes,
    canRead: readableTypes.length > 0,
    canReadReceived: dgii && readableTypes.includes('PURCHASE'),
    canCreate: creatableTypes.length > 0,
    canUpdate: updatableTypes.length > 0,
    isLoading,
  }
}
