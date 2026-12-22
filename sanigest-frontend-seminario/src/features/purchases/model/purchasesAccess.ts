import { skipToken } from '@reduxjs/toolkit/query'
import { useGetCompanySettingsQuery } from '@/features/company-settings/api/companySettingsApi'
import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'
import { DEFAULT_QUANTITY_DECIMALS } from '@/shared/lib/quantity'
import { PURCHASE_TYPES, type PurchaseType } from './types'

export type PurchasesAccess = {
  /** Tipos que la membresía puede ver, crear y editar (vacío si el flag está apagado). */
  readableTypes: readonly PurchaseType[]
  creatableTypes: readonly PurchaseType[]
  updatableTypes: readonly PurchaseType[]
  /** Puede ver, crear o editar al menos un tipo. */
  canRead: boolean
  canCreate: boolean
  canUpdate: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a compras y gastos. Igual que el backend (docs/purchase-api.md): compras y activos
 * usan `PURCHASES_*`; gastos, `EXPENSES_*`. Solo oculta: purchasing-service autoriza cada operación.
 */
export function usePurchasesAccess(): PurchasesAccess {
  const purchases = {
    read: usePermission('PURCHASES_READ'), create: usePermission('PURCHASES_CREATE'), update: usePermission('PURCHASES_UPDATE'),
  }
  const expenses = {
    read: usePermission('EXPENSES_READ'), create: usePermission('EXPENSES_CREATE'), update: usePermission('EXPENSES_UPDATE'),
  }
  // Una compra lee cada producto en Catalog Service: sin PRODUCTS_READ no se puede crear ni editar.
  const products = usePermission('PRODUCTS_READ')
  const { isLoading } = useActivePermissions()
  const types = (action: 'read' | 'create' | 'update') => (featureFlags.purchases
    ? PURCHASE_TYPES.filter((type) => (type === 'EXPENSE' ? expenses : purchases)[action]
      && (type !== 'PURCHASE' || action === 'read' || products))
    : [])
  const readableTypes = types('read')
  const creatableTypes = types('create')
  const updatableTypes = types('update')
  return {
    readableTypes, creatableTypes, updatableTypes,
    canRead: readableTypes.length > 0,
    canCreate: creatableTypes.length > 0,
    canUpdate: updatableTypes.length > 0,
    isLoading,
  }
}

export const DEFAULT_ITBIS_RATE = '18.00'
export const DEFAULT_CREDIT_TERM_DAYS = 30

export type PurchaseDefaults = { itbisRate: string; creditTermDays: number; quantityDecimals: number }

/**
 * Valores de la configuración de la empresa que usa el formulario. Sin `COMPANY_SETTINGS_READ` no se pide; con error
 * o mientras carga, se usan los valores por defecto.
 */
export function usePurchaseDefaults(companyId: number): PurchaseDefaults {
  const canRead = usePermission('COMPANY_SETTINGS_READ')
  const { data } = useGetCompanySettingsQuery(canRead ? companyId : skipToken)
  return {
    itbisRate: data?.fiscal.itbisRate ?? DEFAULT_ITBIS_RATE,
    creditTermDays: data?.finance.defaultCreditTermDays ?? DEFAULT_CREDIT_TERM_DAYS,
    quantityDecimals: data?.general.quantityDecimals ?? DEFAULT_QUANTITY_DECIMALS,
  }
}
