import { useActivePermissions, usePermission } from '@/hooks/company/usePermission'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'

const t = translator('invoices')

export const NEEDS_CUSTOMERS_AND_PRODUCTS =
  t('needsPermissions')

export type InvoicesAccess = {
  /** The flag is active and the membership has `INVOICES_READ`. */
  canRead: boolean
  /** Can create invoices: `INVOICES_CREATE` plus `CUSTOMERS_READ` (choosing the customer) and `PRODUCTS_READ` (lines). */
  canCreate: boolean
  /** Can edit (and issue) drafts. `INVOICES_UPDATE` does not exist: the same is required as for creating. */
  canUpdate: boolean
  /** Resending a rejected invoice to the DGII: `INVOICES_RESEND`, also with an expired subscription. */
  canResend: boolean
  /** Setting the price of a line by hand: `PRICES_OVERRIDE` (OWNER, ADMIN and BILLER). */
  canOverridePrices: boolean
  /** Issuing credit notes: `INVOICES_CANCEL` (OWNER and ADMIN). */
  canCredit: boolean
  /**
   * With `INVOICES_CREATE` but without `CUSTOMERS_READ` or `PRODUCTS_READ`: why creating or editing is not offered.
   * `null` if they can write or if they do not even have `INVOICES_CREATE` (there is nothing to explain).
   */
  createBlockedReason: string | null
  /** Indicators of the list (invoiced, collected, outstanding): they are the company's sales, they require `SALES_READ`. */
  canSeeTotals: boolean
  /** Permissions still loading: do not show "Sin acceso" yet. */
  isLoading: boolean
}

/**
 * Only place that decides the access to invoicing: `INVOICES_READ` (OWNER, ADMIN,
 * BILLER, CASHIER, SELLER, ACCOUNTANT, VIEWER) and `INVOICES_CREATE` (OWNER, ADMIN, BILLER, SELLER), which also edits and issues
 * drafts. Writing also requires `CUSTOMERS_READ` and `PRODUCTS_READ` (billing-service reads the customer and each product). It only
 * hides: billing-service authorizes each operation.
 */
export function useInvoicesAccess(): InvoicesAccess {
  const read = usePermission('INVOICES_READ')
  const create = usePermission('INVOICES_CREATE')
  const resend = usePermission('INVOICES_RESEND')
  const override = usePermission('PRICES_OVERRIDE')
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
    canOverridePrices: canWrite && override,
    canCredit: featureFlags.invoices && read && cancel,
    canSeeTotals: featureFlags.invoices && read && sales,
    createBlockedReason: blocked ? NEEDS_CUSTOMERS_AND_PRODUCTS : null,
    isLoading,
  }
}
