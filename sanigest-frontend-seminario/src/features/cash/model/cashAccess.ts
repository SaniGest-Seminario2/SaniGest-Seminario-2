import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CashAccess = {
  /** Abre, cierra y cobra en **su** turno (`PAYMENTS_CREATE`: OWNER, ADMIN y CASHIER). */
  canOperate: boolean
  /** Ve el historial de turnos de todos los cajeros (ver la nota de abajo). */
  canReadAll: boolean
  /** Ve el listado de facturas pendientes (`RECEIVABLES_READ`). */
  canReadReceivables: boolean
  /** Ve algo del módulo: la caja o el historial. */
  canSee: boolean
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a caja (propuesta: no hay permisos de caja en company-service; ver
 * ../api/contract.md). El historial de todos pedía `FINANCE_READ`, pero en `CompanyRolePermissions` VIEWER también
 * lo tiene (READ_ONLY) y no debe ver el módulo: mientras no exista un permiso propio se exige además `FINANCE_MANAGE`
 * (OWNER, ADMIN y ACCOUNTANT). Solo oculta: el servidor autoriza cada operación.
 */
export function useCashAccess(): CashAccess {
  const operate = usePermission('PAYMENTS_CREATE')
  const readAll = usePermission(['FINANCE_READ', 'FINANCE_MANAGE'])
  const receivables = usePermission('RECEIVABLES_READ')
  const { isLoading } = useActivePermissions()
  const on = featureFlags.cash
  const canOperate = on && operate
  const canReadAll = on && readAll
  return { canOperate, canReadAll, canReadReceivables: on && receivables, canSee: canOperate || canReadAll, isLoading }
}
