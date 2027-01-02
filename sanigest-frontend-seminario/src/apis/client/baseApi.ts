import { createApi } from '@reduxjs/toolkit/query/react'
import { baseQuery } from './baseQuery'

/**
 * The application's single API; each feature adds its endpoints with `injectEndpoints`. Without `retry`: only the
 * 401 is repeated (in `baseQuery`), because repeating a write after a 504 could duplicate it.
 */
export const baseApi = createApi({
  reducerPath: 'api',
  baseQuery,
  tagTypes: ['Me', 'MyCompanies', 'MyInvitations', 'Company', 'CompanyModule', 'Permissions', 'Member', 'Invitation', 'Customer', 'CompanySettings', 'Supplier',
    'Product', 'ProductCategory', 'ProductBrand', 'PriceList', 'Warehouse', 'StockTransfer', 'Purchase', 'Invoice', 'Quote', 'RecurringInvoice', 'Receivable', 'ReminderSchedule', 'Payable', 'CashSession', 'Movement', 'MoneyAccount', 'Reconciliation', 'Subscription', 'FiscalSequence', 'ReceivedInvoice', 'MonthClosing', 'TaxFiling'],
  endpoints: () => ({}),
})

/**
 * Business route under the company. An invalid id is a programming error (a `/companies/0/...` route would only
 * produce a confusing 400), which is why it throws instead of returning an API error.
 */
export function companyPath(companyId: number, path: string): string {
  if (!Number.isInteger(companyId) || companyId <= 0) {
    // eslint-disable-next-line no-restricted-syntax -- for the programmer, it is not shown
    throw new Error('companyPath: the company id must be a positive integer')
  }
  const suffix = path === '' ? '' : path.startsWith('/') ? path : `/${path}`
  return `/companies/${companyId}${suffix}`
}
