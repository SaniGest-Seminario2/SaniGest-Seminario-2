import { useActivePermissions, usePermission } from '@/features/company/usePermission'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'

const t = translator('invoices')

export const NEEDS_CUSTOMERS_AND_PRODUCTS =
  t('needsPermissions')

export type InvoicesAccess = {
  /** El flag está activo y la membresía tiene `INVOICES_READ`. */
  canRead: boolean
  /** Puede crear facturas: `INVOICES_CREATE` más `CUSTOMERS_READ` (elegir el cliente) y `PRODUCTS_READ` (líneas). */
  canCreate: boolean
  /** Puede editar (y emitir) borradores. No existe `INVOICES_UPDATE`: se exige lo mismo que para crear. */
  canUpdate: boolean
  /** Reenviar a la DGII una factura rechazada: `INVOICES_RESEND`, también con la suscripción vencida. */
  canResend: boolean
  /** Emitir notas de crédito: `INVOICES_CANCEL` (OWNER y ADMIN). */
  canCredit: boolean
  /**
   * Con `INVOICES_CREATE` pero sin `CUSTOMERS_READ` o `PRODUCTS_READ`: por qué no se ofrece crear ni editar. `null` si
   * puede escribir o si ni siquiera tiene `INVOICES_CREATE` (no hay nada que explicar).
   */
  createBlockedReason: string | null
  /** Indicadores del listado (facturado, cobrado, pendiente): son las ventas de la empresa, exigen `SALES_READ`. */
  canSeeTotals: boolean
  /** Permisos aún cargando: no mostrar "Sin acceso" todavía. */
  isLoading: boolean
}

/**
 * Único lugar que decide el acceso a facturación (docs/invoice-api.md del backend, "Permisos"): `INVOICES_READ`
 * (OWNER, ADMIN, BILLER, CASHIER, SELLER, ACCOUNTANT, VIEWER) e `INVOICES_CREATE` (OWNER, ADMIN, BILLER, SELLER), que también edita y
 * emite borradores. Escribir exige además `CUSTOMERS_READ` y `PRODUCTS_READ` (billing-service lee el cliente y cada
 * producto). Solo oculta: billing-service autoriza cada operación.
 */
export function useInvoicesAccess(): InvoicesAccess {
  const read = usePermission('INVOICES_READ')
  const create = usePermission('INVOICES_CREATE')
  const resend = usePermission('INVOICES_RESEND')
  const cancel = usePermission('INVOICES_CANCEL')
  const customers = usePermission('CUSTOMERS_READ')
  const products = usePermission('PRODUCTS_READ')
  const sales = usePermission('SALES_READ')
  const { isLoading } = useActivePermissions()
  const canWrite = featureFlags.invoices && create && customers && products
  const blocked = featureFlags.invoices && create && !canWrite
  return {
    canRead: featureFlags.invoices && read,
    canCreate: canWrite,
    canUpdate: canWrite,
    canResend: featureFlags.invoices && resend && customers,
    canCredit: featureFlags.invoices && read && cancel,
    canSeeTotals: featureFlags.invoices && read && sales,
    createBlockedReason: blocked ? NEEDS_CUSTOMERS_AND_PRODUCTS : null,
    isLoading,
  }
}
