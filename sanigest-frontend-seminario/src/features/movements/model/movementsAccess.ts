import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import { featureFlags } from '@/shared/config/env'
import type { MovementOrigin } from './types'

export type MovementsAccess = {
  /** The flag is active and the membership has `FINANCE_READ`: screen, detail and menu. */
  canRead: boolean
  /** "+ Nuevo movimiento", "Cuentas", voiding and attaching supporting documents: `FINANCE_MANAGE`. */
  canCreate: boolean
  /** "Exportar CSV": `REPORTS_EXPORT`. */
  canExport: boolean
  /** "Consultar origen": the user can open that source's module. A manual movement has none. */
  canOpenOrigin: (origin: MovementOrigin) => boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to income and expenses (company-service's `CompanyRolePermissions`):
 * `FINANCE_READ` (OWNER, ADMIN, ACCOUNTANT and VIEWER), `FINANCE_MANAGE` and `REPORTS_EXPORT` (OWNER, ADMIN and
 * ACCOUNTANT). It only hides: the server authorizes.
 */
export function useMovementsAccess(): MovementsAccess {
  const read = usePermission('FINANCE_READ')
  const manage = usePermission('FINANCE_MANAGE')
  const exportReports = usePermission('REPORTS_EXPORT')
  const { canRead: receivables } = useReceivablesAccess()
  const { canRead: payables } = usePayablesAccess()
  const { canRead: invoices } = useInvoicesAccess()
  const { canRead: purchases } = usePurchasesAccess()
  const { isLoading } = useActivePermissions()
  const readable: Readonly<Record<MovementOrigin, boolean>> = {
    COLLECTION: receivables, CASH_SALE: invoices, SUPPLIER_PAYMENT: payables, CASH_PURCHASE: purchases,
    CREDIT_NOTE_REFUND: invoices, SUPPLIER_NOTE: purchases, MANUAL: false,
  }
  const canRead = featureFlags.movements && read
  return {
    canRead, canCreate: canRead && manage, canExport: canRead && exportReports,
    canOpenOrigin: (origin) => readable[origin],
    isLoading,
  }
}
