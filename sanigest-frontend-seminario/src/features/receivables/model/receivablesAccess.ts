import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type ReceivablesAccess = {
  /** El flag está activo y la membresía tiene `RECEIVABLES_READ`. */
  canRead: boolean
  /** Puede ver el historial de cobros (`PAYMENTS_READ`). */
  canReadPayments: boolean
  /** Puede registrar cobros (`PAYMENTS_CREATE`: OWNER, ADMIN, CASHIER y SELLER). */
  canCollect: boolean
  /** Puede eliminar saldos iniciales (`RECEIVABLES_MANAGE`: OWNER, ADMIN y ACCOUNTANT). */
  canManage: boolean
  /** Puede importarlos: además hay que leer los clientes (`CUSTOMERS_READ`). */
  canImport: boolean
  /** Puede enviar recordatorios de cobro: el correo está en la ficha del cliente (`CUSTOMERS_READ`). El plan lo comprueba el servidor. */
  canRemind: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a cuentas por cobrar (`CompanyRolePermissions` de company-service):
 * `RECEIVABLES_READ` (todos los roles con acceso a ventas), `PAYMENTS_READ` y `PAYMENTS_CREATE` (OWNER, ADMIN,
 * CASHIER y SELLER; BILLER y ACCOUNTANT ven pero no cobran) y `RECEIVABLES_MANAGE` (saldos iniciales y
 * recordatorios). Solo oculta: el servidor
 * autoriza cada operación.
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
