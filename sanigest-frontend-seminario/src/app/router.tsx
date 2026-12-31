import { createBrowserRouter, Navigate, Outlet, type RouteObject } from 'react-router'
import { SessionGate } from '@/features/session/SessionGate'
import { AppLayout } from '@/layouts/AppLayout'
import { NotFoundPage } from '@/pages/pages'
import { NavigationProgress } from '@/layouts/NavigationProgress'
import { LoadingScreen } from '@/shared/ui'
import { CompanyAccountOnly, RequireAnyPermission, RequireCompany, RootRedirect } from './guards'
import { page } from './page'
import { AppError, PageError } from './RouteError'

/** Exported so that the tests can mount them with `createMemoryRouter`. */
export const routes: RouteObject[] = [
  {
    element: <><NavigationProgress /><SessionGate><Outlet /></SessionGate></>,
    // The code of the first screen, when the application opens directly on it.
    HydrateFallback: LoadingScreen,
    errorElement: <AppError />,
    children: [
      { index: true, element: <RootRedirect /> },
      // Onboarding: OnboardingLayout, without an active company.
      { path: 'welcome', lazy: page(() => import('@/features/onboarding/WelcomePage'), 'WelcomePage') },
      {
        element: <CompanyAccountOnly><Outlet /></CompanyAccountOnly>,
        children: [{ path: 'companies/new', lazy: page(() => import('@/features/companies/RegisterCompanyPage'), 'RegisterCompanyPage') }],
      },
      { path: 'invitations', lazy: page(() => import('@/features/invitations/MyInvitationsPage'), 'MyInvitationsPage') },
      { path: 'invitations/accept', lazy: page(() => import('@/features/invitations/AcceptInvitationPage'), 'AcceptInvitationPage') },
      // SaniGest owners: it does not depend on any company. Without the role it answers "Página no encontrada".
      {
        path: 'platform',
        lazy: page(() => import('@/features/platform/PlatformArea'), 'PlatformArea'),
        children: [{
          errorElement: <PageError />,
          children: [
            { index: true, element: <Navigate to="/platform/summary" replace /> },
            { path: 'summary', lazy: page(() => import('@/features/platform/PlatformSummaryPage'), 'PlatformSummaryPage') },
            { path: 'companies', lazy: page(() => import('@/features/platform/PlatformCompaniesPage'), 'PlatformCompaniesPage') },
            { path: 'companies/:companyId', lazy: page(() => import('@/features/platform/PlatformCompanyPage'), 'PlatformCompanyRoute') },
            { path: 'subscriptions', lazy: page(() => import('@/features/platform/PlatformSubscriptionsPage'), 'PlatformSubscriptionsPage') },
            { path: 'accesses', lazy: page(() => import('@/features/platform/PlatformAccessesPage'), 'PlatformAccessesPage') },
          ],
        }],
      },
      // Accountant of two or more companies: it does not depend on the active one either. Whoever is not one goes back to the
      // welcome page.
      {
        path: 'clients',
        lazy: page(() => import('@/features/clients/ClientsArea'), 'ClientsArea'),
        children: [{ index: true, errorElement: <PageError />, lazy: page(() => import('@/features/clients/ClientsPage'), 'ClientsPage') }],
      },
      // With an active company: AppLayout. (AuthLayout: only what comes before the session, in SessionGate.)
      {
        element: <RequireCompany />,
        children: [
          // Last step of the registration: with the company already active, but still outside the menu.
          { path: 'companies/plan', lazy: page(() => import('@/features/subscription/ChoosePlanPage'), 'ChoosePlanPage') },
          {
            element: <AppLayout />,
            children: [{
              // A screen that fails leaves the menu in place.
              errorElement: <PageError />,
              children: [
                { path: 'profile', lazy: page(() => import('@/features/profile/ProfilePage'), 'ProfilePage') },
                {
                  path: 'team',
                  element: (
                    <RequireAnyPermission permissions={['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ']}><Outlet /></RequireAnyPermission>
                  ),
                  children: [{
                    lazy: page(() => import('@/features/team/TeamPage'), 'TeamPage'),
                    children: [
                      { index: true, lazy: page(() => import('@/features/team/TeamPage'), 'TeamIndexRedirect') },
                      { path: 'company', lazy: page(() => import('@/features/team/CompanyTab'), 'CompanyTab', 'COMPANY_READ') },
                      // Behind VITE_FEATURE_COMPANY_SETTINGS: with the flag off it answers "Página no encontrada".
                      { path: 'settings', lazy: page(() => import('@/features/company-settings/CompanySettingsTab'), 'CompanySettingsRoute') },
                      { path: 'receipts', lazy: page(() => import('@/features/fiscal-sequences/FiscalSequencesTab'), 'FiscalSequencesTab', ['COMPANY_SETTINGS_READ', 'DGII_MODULES']) },
                      { path: 'subscription', lazy: page(() => import('@/features/subscription/SubscriptionTab'), 'SubscriptionTab', 'SUBSCRIPTION_READ') },
                      { path: 'members', lazy: page(() => import('@/features/team/MembersTab'), 'MembersTab', 'MEMBERS_READ') },
                      { path: 'invitations', lazy: page(() => import('@/features/team/InvitationsTab'), 'InvitationsTab', 'INVITATIONS_READ') },
                    ],
                  }],
                },
                // Behind VITE_FEATURE_CUSTOMERS, except creation and import. `new` and `import` are fixed segments: they always win over `:customerId`.
                { path: 'customers', lazy: page(() => import('@/features/customers/CustomersListPage'), 'CustomersListRoute') },
                { path: 'customers/new', lazy: page(() => import('@/features/customers/NewCustomerPage'), 'NewCustomerPage', 'CUSTOMERS_CREATE') },
                { path: 'customers/import', lazy: page(() => import('@/features/customers/ImportCustomersPage'), 'ImportCustomersPage', 'CUSTOMERS_CREATE') },
                { path: 'customers/:customerId', lazy: page(() => import('@/features/customers/CustomerDetailPage'), 'CustomerDetailRoute') },
                { path: 'customers/:customerId/edit', lazy: page(() => import('@/features/customers/EditCustomerPage'), 'EditCustomerRoute') },
                // Behind VITE_FEATURE_SUPPLIERS: with the flag off it answers "Página no encontrada".
                { path: 'suppliers', lazy: page(() => import('@/features/suppliers/SuppliersListPage'), 'SuppliersListRoute') },
                { path: 'suppliers/new', lazy: page(() => import('@/features/suppliers/NewSupplierPage'), 'SuppliersRoute') },
                { path: 'suppliers/import', lazy: page(() => import('@/features/suppliers/ImportSuppliersPage'), 'ImportSuppliersRoute') },
                { path: 'suppliers/:supplierId', lazy: page(() => import('@/features/suppliers/SupplierDetailPage'), 'SupplierDetailRoute') },
                { path: 'suppliers/:supplierId/edit', lazy: page(() => import('@/features/suppliers/EditSupplierPage'), 'EditSupplierRoute') },
                // Behind VITE_FEATURE_PRODUCTS: with the flag off it answers "Página no encontrada".
                { path: 'inventory', lazy: page(() => import('@/features/inventory/StockLevelsPage'), 'StockLevelsRoute') },
                { path: 'inventory/lots', lazy: page(() => import('@/features/inventory/LotsPage'), 'LotsRoute') },
                { path: 'inventory/serials', lazy: page(() => import('@/features/inventory/SerialsPage'), 'SerialsRoute') },
                { path: 'inventory/warehouses', lazy: page(() => import('@/features/inventory/WarehousesPage'), 'WarehousesRoute') },
                { path: 'inventory/warehouses/:warehouseId', lazy: page(() => import('@/features/inventory/WarehousePage'), 'WarehouseRoute') },
                { path: 'inventory/transfers', lazy: page(() => import('@/features/inventory/TransfersPage'), 'TransfersRoute') },
                { path: 'inventory/transfers/new', lazy: page(() => import('@/features/inventory/TransferFormPage'), 'NewTransferRoute') },
                { path: 'inventory/transfers/:transferId', lazy: page(() => import('@/features/inventory/TransferDetailPage'), 'TransferDetailRoute') },
                { path: 'inventory/transfers/:transferId/edit', lazy: page(() => import('@/features/inventory/TransferFormPage'), 'EditTransferRoute') },
                { path: 'products', lazy: page(() => import('@/features/products/ProductsListPage'), 'ProductsListRoute') },
                { path: 'products/new', lazy: page(() => import('@/features/products/NewProductPage'), 'NewProductRoute') },
                { path: 'products/count', lazy: page(() => import('@/features/products/StockCountPage'), 'StockCountRoute') },
                { path: 'products/import', lazy: page(() => import('@/features/products/ImportProductsPage'), 'ImportProductsRoute') },
                { path: 'products/:productId', lazy: page(() => import('@/features/products/ProductDetailPage'), 'ProductDetailRoute') },
                { path: 'products/:productId/edit', lazy: page(() => import('@/features/products/EditProductPage'), 'EditProductRoute') },
                // Behind VITE_FEATURE_PURCHASES: with the flag off it answers "Página no encontrada".
                { path: 'purchases', lazy: page(() => import('@/features/purchases/PurchasesListPage'), 'PurchasesListRoute') },
                { path: 'purchases/new', lazy: page(() => import('@/features/purchases/NewPurchasePage'), 'NewPurchaseRoute') },
                { path: 'purchases/received', lazy: page(() => import('@/features/purchases/received/ReceivedInvoicesListPage'), 'ReceivedInvoicesRoute') },
                { path: 'purchases/received/:receivedId', lazy: page(() => import('@/features/purchases/received/ReceivedInvoicePage'), 'ReceivedInvoiceRoute') },
                { path: 'purchases/:purchaseId', lazy: page(() => import('@/features/purchases/PurchaseDetailPage'), 'PurchaseDetailRoute') },
                { path: 'purchases/:purchaseId/edit', lazy: page(() => import('@/features/purchases/EditPurchasePage'), 'EditPurchaseRoute') },
                // Behind VITE_FEATURE_DASHBOARD and REPORTS_READ: with the flag off it answers "Página no encontrada".
                { path: 'dashboard', lazy: page(() => import('@/features/dashboard/DashboardPage'), 'DashboardRoute') },
                // Behind VITE_FEATURE_SALES and SALES_READ: with the flag off it answers "Página no encontrada".
                { path: 'sales', lazy: page(() => import('@/features/sales/SalesListPage'), 'SalesListRoute') },
                { path: 'sales/:invoiceId', lazy: page(() => import('@/features/sales/SaleDetailPage'), 'SaleDetailRoute') },
                // Behind VITE_FEATURE_INVOICES: with the flag off it answers "Página no encontrada".
                { path: 'pos', lazy: page(() => import('@/features/pos/PointOfSalePage'), 'PointOfSaleRoute') },
                { path: 'invoices', lazy: page(() => import('@/features/invoices/InvoicesListPage'), 'InvoicesListRoute') },
                { path: 'invoices/new', lazy: page(() => import('@/features/invoices/NewInvoicePage'), 'NewInvoiceRoute') },
                { path: 'invoices/quotes', lazy: page(() => import('@/features/quotes/QuotesListPage'), 'QuotesListRoute') },
                { path: 'invoices/quotes/new', lazy: page(() => import('@/features/quotes/NewQuotePage'), 'NewQuoteRoute') },
                { path: 'invoices/quotes/:quoteId', lazy: page(() => import('@/features/quotes/QuoteDetailPage'), 'QuoteDetailRoute') },
                { path: 'invoices/quotes/:quoteId/edit', lazy: page(() => import('@/features/quotes/EditQuotePage'), 'EditQuoteRoute') },
                { path: 'invoices/recurring', lazy: page(() => import('@/features/recurring-invoices/RecurringListPage'), 'RecurringListRoute') },
                { path: 'invoices/recurring/new', lazy: page(() => import('@/features/recurring-invoices/NewRecurringPage'), 'NewRecurringRoute') },
                { path: 'invoices/recurring/:recurringId', lazy: page(() => import('@/features/recurring-invoices/RecurringDetailPage'), 'RecurringDetailRoute') },
                { path: 'invoices/recurring/:recurringId/edit', lazy: page(() => import('@/features/recurring-invoices/EditRecurringPage'), 'EditRecurringRoute') },
                { path: 'invoices/:invoiceId', lazy: page(() => import('@/features/invoices/InvoiceDetailPage'), 'InvoiceDetailRoute') },
                { path: 'invoices/:invoiceId/edit', lazy: page(() => import('@/features/invoices/EditInvoicePage'), 'EditInvoiceRoute') },
                { path: 'invoices/:invoiceId/credit-notes/:noteId', lazy: page(() => import('@/features/invoices/CreditNotePage'), 'CreditNoteRoute') },
                // Behind VITE_FEATURE_RECEIVABLES: with the flag off it answers "Página no encontrada".
                { path: 'receivables', lazy: page(() => import('@/features/receivables/ReceivablesListPage'), 'ReceivablesListRoute') },
                { path: 'receivables/by-customer', lazy: page(() => import('@/features/receivables/ReceivablesAgingPage'), 'ReceivablesAgingRoute') },
                { path: 'receivables/import', lazy: page(() => import('@/features/receivables/ImportReceivablesPage'), 'ImportReceivablesRoute') },
                { path: 'receivables/:invoiceId', lazy: page(() => import('@/features/receivables/ReceivableDetailPage'), 'ReceivableDetailRoute') },
                // Behind VITE_FEATURE_PAYABLES: with the flag off it answers "Página no encontrada".
                { path: 'payables', lazy: page(() => import('@/features/payables/PayablesListPage'), 'PayablesListRoute') },
                { path: 'payables/by-supplier', lazy: page(() => import('@/features/payables/PayablesAgingPage'), 'PayablesAgingRoute') },
                { path: 'payables/import', lazy: page(() => import('@/features/payables/ImportPayablesPage'), 'ImportPayablesRoute') },
                { path: 'payables/:purchaseId', lazy: page(() => import('@/features/payables/PayableDetailPage'), 'PayableDetailRoute') },
                // Behind VITE_FEATURE_MOVEMENTS and FINANCE_READ: with the flag off it answers "Página no encontrada".
                { path: 'movements', lazy: page(() => import('@/features/movements/MovementsPage'), 'MovementsRoute') },
                { path: 'movements/reconciliation', lazy: page(() => import('@/features/reconciliation/ReconciliationPage'), 'ReconciliationRoute') },
                { path: 'movements/reconciliation/import', lazy: page(() => import('@/features/reconciliation/ImportStatementPage'), 'ImportStatementRoute') },
                // Behind VITE_FEATURE_REPORTS, REPORTS_READ and FINANCE_READ. Each report has its URL.
                { path: 'reports', lazy: page(() => import('@/features/reports/ReportsPage'), 'ReportsIndexRoute') },
                { path: 'reports/income-statement', lazy: page(() => import('@/features/reports/ReportsPage'), 'ReportsRoute') },
                { path: 'reports/cash-flow', lazy: page(() => import('@/features/reports/ReportsPage'), 'ReportsRoute') },
                { path: 'reports/month-closing', lazy: page(() => import('@/features/reports/ReportsPage'), 'ReportsRoute') },
                // Also PURCHASES_READ and EXPENSES_READ.
                { path: 'reports/606', lazy: page(() => import('@/features/reports/ReportsPage'), 'Report606Route') },
                // Also INVOICES_READ and PAYMENTS_READ.
                { path: 'reports/607', lazy: page(() => import('@/features/reports/ReportsPage'), 'SalesFormatRoute') },
                { path: 'reports/608', lazy: page(() => import('@/features/reports/ReportsPage'), 'SalesFormatRoute') },
                // The permissions of the 606 and the 607.
                { path: 'reports/it1', lazy: page(() => import('@/features/reports/ReportsPage'), 'It1Route') },
                // Behind VITE_FEATURE_CASH: with the flag off it answers "Página no encontrada".
                { path: 'cash', lazy: page(() => import('@/features/cash/CashPage'), 'CashRoute') },
                { path: 'cash/sessions', lazy: page(() => import('@/features/cash/CashSessionsPage'), 'CashSessionsRoute') },
                { path: 'cash/sessions/:sessionId', lazy: page(() => import('@/features/cash/CashSessionDetailPage'), 'CashSessionDetailRoute') },
              ],
            }],
          },
        ],
      },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

export function createAppRouter() {
  return createBrowserRouter(routes)
}
