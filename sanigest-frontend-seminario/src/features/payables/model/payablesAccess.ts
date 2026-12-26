import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { PURCHASE_TYPES, type PurchaseType } from '@/features/purchases/model/types'
import { featureFlags } from '@/shared/config/env'

export type PayablesAccess = {
  /** El flag está activo y la membresía tiene `PAYABLES_READ` (pantalla, indicadores e historial). */
  canRead: boolean
  /** Puede registrar pagos e importar saldos iniciales (`PAYABLES_MANAGE`: OWNER, ADMIN y ACCOUNTANT, propuesta). */
  canPay: boolean
  /** Tipos que puede leer: compras y activos con `PURCHASES_READ`; gastos con `EXPENSES_READ`. */
  readableTypes: readonly PurchaseType[]
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/** El permiso que exige leer (y enlazar) un registro de ese tipo, igual que el listado de compras. */
export const readPermissionOf = (type: PurchaseType) => (type === 'EXPENSE' ? 'EXPENSES_READ' : 'PURCHASES_READ')

/**
 * Único lugar que decide el acceso a cuentas por pagar: `PAYABLES_READ` (OWNER, ADMIN, PURCHASING_MANAGER, ACCOUNTANT y
 * VIEWER) y `PAYABLES_MANAGE` para pagar. El backend además filtra las filas por tipo con `PURCHASES_READ` o
 * `EXPENSES_READ`: el filtro "Tipo" solo ofrece los que se pueden leer. Solo oculta: el servidor autoriza.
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
