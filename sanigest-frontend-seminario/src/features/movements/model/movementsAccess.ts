import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { usePayablesAccess } from '@/features/payables/model/payablesAccess'
import { usePurchasesAccess } from '@/features/purchases/model/purchasesAccess'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import { featureFlags } from '@/shared/config/env'
import type { MovementOrigin } from './types'

export type MovementsAccess = {
  /** El flag está activo y la membresía tiene `FINANCE_READ`: pantalla, detalle y menú. */
  canRead: boolean
  /** "+ Nuevo movimiento", "Cuentas", anular y adjuntar soportes: `FINANCE_MANAGE`. */
  canCreate: boolean
  /** "Exportar CSV": `REPORTS_EXPORT`. */
  canExport: boolean
  /** "Consultar origen": el usuario puede abrir el módulo de ese origen. Un movimiento manual no tiene. */
  canOpenOrigin: (origin: MovementOrigin) => boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a ingresos y egresos (`CompanyRolePermissions` de company-service): `FINANCE_READ`
 * (OWNER, ADMIN, ACCOUNTANT y VIEWER), `FINANCE_MANAGE` y `REPORTS_EXPORT` (OWNER, ADMIN y ACCOUNTANT). Solo oculta: el
 * servidor autoriza.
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
