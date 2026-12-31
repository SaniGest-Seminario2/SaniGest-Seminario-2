/**
 * Permissions the frontend uses (the names match Company Service's `CompanyPermission`). Typing them prevents a
 * misspelling from hiding a screen forever without anyone noticing: `usePermission('MEMBER_READ')` does not compile.
 * Add here only the ones some screen checks.
 */
export const PERMISSIONS = [
  'COMPANY_READ',
  'COMPANY_OWNERSHIP_TRANSFER',
  'COMPANY_SETTINGS_READ',
  'COMPANY_SETTINGS_UPDATE',
  // Subscription to SaniGest: paying and changing the plan belong only to the owner.
  'SUBSCRIPTION_READ',
  'SUBSCRIPTION_MANAGE',
  'MEMBERS_READ',
  'MEMBERS_UPDATE_ROLE',
  'MEMBERS_UPDATE_STATUS',
  'MEMBERS_REMOVE',
  'MEMBERS_INVITE',
  'INVITATIONS_READ',
  'INVITATIONS_REVOKE',
  'INVITATIONS_RESEND',
  'CUSTOMERS_READ',
  'CUSTOMERS_CREATE',
  'CUSTOMERS_UPDATE',
  'SUPPLIERS_READ',
  'SUPPLIERS_CREATE',
  'SUPPLIERS_UPDATE',
  'PRODUCTS_READ',
  // Cost, profit, margin and stock value: BILLER, CASHIER and SELLER do not have it (the server omits them).
  'PRODUCTS_COST_READ',
  'PRODUCTS_CREATE',
  'PRODUCTS_UPDATE',
  // Stock history of a product: all the roles have it.
  'INVENTORY_READ',
  // Adjustments and physical count: OWNER, ADMIN and PURCHASING_MANAGER.
  'INVENTORY_MANAGE',
  // Purchases and assets (PURCHASES_*) and expenses (EXPENSES_*): see src/features/purchases/api/contract.md.
  'PURCHASES_READ',
  'PURCHASES_CREATE',
  'PURCHASES_UPDATE',
  'EXPENSES_READ',
  'EXPENSES_CREATE',
  'EXPENSES_UPDATE',
  // Sales (src/features/sales/api/contract.md): query of issued invoices.
  'SALES_READ',
  // Dashboard (the backend's docs/analytics-api.md): OWNER, ADMIN, ACCOUNTANT and VIEWER have it.
  'REPORTS_READ',
  // Projection and alerts: the same roles as REPORTS_READ, but only if the company's plan is Pro.
  'INSIGHTS_READ',
  // Downloading data (sales CSV): OWNER, ADMIN and ACCOUNTANT.
  'REPORTS_EXPORT',
  // Invoicing: Company Service does not define INVOICES_UPDATE; editing a draft requires
  // INVOICES_CREATE (src/features/invoices/api/contract.md).
  'INVOICES_READ',
  'INVOICES_CREATE',
  // Resending a rejected invoice to the DGII; it is kept with an expired subscription.
  'INVOICES_RESEND',
  // Issuing credit notes (that is how an issued invoice is voided): OWNER and ADMIN.
  'INVOICES_CANCEL',
  // Accounts receivable and collections (src/features/receivables/api/contract.md).
  // RECEIVABLES_MANAGE: opening balances.
  'RECEIVABLES_READ',
  'RECEIVABLES_MANAGE',
  'PAYMENTS_READ',
  'PAYMENTS_CREATE',
  // Accounts payable and supplier payments (src/features/payables/api/contract.md). PAYABLES_MANAGE records
  // payments (proposal: there is no PAYMENTS_* on the supplier side).
  'PAYABLES_READ',
  'PAYABLES_MANAGE',
  // Cash register (src/features/cash/api/contract.md): shift history of all the cashiers.
  'CASH_SESSIONS_READ',
  // Income and expenses (src/features/movements/api/contract.md): FINANCE_MANAGE records manual movements.
  'FINANCE_READ',
  'FINANCE_MANAGE',
  // Month close (the backend's docs/month-close.md): closing, OWNER, ADMIN and ACCOUNTANT; reopening, OWNER and ADMIN.
  'MONTHS_CLOSE',
  'MONTHS_REOPEN',
  // Modules of the Dominican tax authority, besides the permission of each one: only Dominican companies have it.
  'DGII_MODULES',
] as const

export type Permission = (typeof PERMISSIONS)[number]
