import { createApi } from '@reduxjs/toolkit/query/react'
import { baseQuery } from './baseQuery'

/**
 * API única de la aplicación; cada feature agrega sus endpoints con `injectEndpoints`. Sin `retry`: solo el 401 se
 * repite (en `baseQuery`), porque repetir una escritura tras un 504 podría duplicarla.
 */
export const baseApi = createApi({
  reducerPath: 'api',
  baseQuery,
  tagTypes: ['Me', 'MyCompanies', 'MyInvitations', 'Company', 'Permissions', 'Member', 'Invitation', 'Customer', 'CompanySettings', 'Supplier',
    'Product', 'Purchase', 'Invoice', 'Quote', 'RecurringInvoice', 'Receivable', 'ReminderSchedule', 'Payable', 'CashSession', 'Movement', 'MoneyAccount', 'Reconciliation', 'Subscription', 'FiscalSequence', 'ReceivedInvoice', 'MonthClosing', 'TaxFiling'],
  endpoints: () => ({}),
})

/**
 * Ruta de negocio bajo la empresa. Un id inválido es un error de programación (una ruta `/companies/0/...` solo
 * produciría un 400 confuso), por eso lanza en vez de devolver un error de API.
 */
export function companyPath(companyId: number, path: string): string {
  if (!Number.isInteger(companyId) || companyId <= 0) {
    // eslint-disable-next-line no-restricted-syntax -- para quien programa, no se muestra
    throw new Error('companyPath: el id de empresa debe ser un entero positivo')
  }
  const suffix = path === '' ? '' : path.startsWith('/') ? path : `/${path}`
  return `/companies/${companyId}${suffix}`
}
