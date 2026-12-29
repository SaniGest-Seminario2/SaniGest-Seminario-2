import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CashAccess = {
  /** Abre, cierra y cobra en **su** turno (`PAYMENTS_CREATE`: OWNER, ADMIN, CASHIER y SELLER). */
  canOperate: boolean
  /** Ve el historial de turnos de todos los cajeros (`CASH_SESSIONS_READ`). */
  canReadAll: boolean
  /** Hace el arqueo de un turno ajeno que venció o no tiene vencimiento (los dos permisos: OWNER y ADMIN). */
  canCloseOthers: boolean
  /** Ve el listado de facturas pendientes (`RECEIVABLES_READ`). */
  canReadReceivables: boolean
  /** Ve algo del módulo: la caja o el historial. */
  canSee: boolean
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a caja (docs/cash-api.md del backend). El historial de todos los cajeros exige
 * `CASH_SESSIONS_READ` (OWNER, ADMIN y ACCOUNTANT). Solo oculta: el servidor autoriza cada operación.
 */
export function useCashAccess(): CashAccess {
  const operate = usePermission('PAYMENTS_CREATE')
  const readAll = usePermission('CASH_SESSIONS_READ')
  const receivables = usePermission('RECEIVABLES_READ')
  const { isLoading } = useActivePermissions()
  const on = featureFlags.cash
  const canOperate = on && operate
  const canReadAll = on && readAll
  return { canOperate, canReadAll, canCloseOthers: canOperate && canReadAll, canReadReceivables: on && receivables, canSee: canOperate || canReadAll, isLoading }
}
