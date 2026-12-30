import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'

export type CashAccess = {
  /** Opens, closes and collects in **their** shift (`PAYMENTS_CREATE`: OWNER, ADMIN, CASHIER and SELLER). */
  canOperate: boolean
  /** Sees the shift history of all the cashiers (`CASH_SESSIONS_READ`). */
  canReadAll: boolean
  /** Counts someone else's shift that expired or has no expiry (both permissions: OWNER and ADMIN). */
  canCloseOthers: boolean
  /** Sees the list of pending invoices (`RECEIVABLES_READ`). */
  canReadReceivables: boolean
  /** Sees something of the module: the register or the history. */
  canSee: boolean
  isLoading: boolean
}

/**
 * Only place that decides the access to the cash register (the backend's docs/cash-api.md). Every cashier's
 * history requires `CASH_SESSIONS_READ` (OWNER, ADMIN and ACCOUNTANT). It only hides: the server authorizes each
 * operation.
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
