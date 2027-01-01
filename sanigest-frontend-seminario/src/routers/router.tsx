import { createBrowserRouter, Navigate, Outlet, type RouteObject } from 'react-router'
import { SessionGate } from './SessionGate'
import { AppLayout } from '@/layouts/AppLayout'
import { NotFoundPage } from '@/components/common/StatusPages'
import { NavigationProgress } from '@/layouts/NavigationProgress'
import { LoadingScreen } from '@/components/ui'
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
      { path: 'welcome', lazy: page(() => import('@/pages/onboarding/WelcomePage'), 'WelcomePage') },
      {
        element: <CompanyAccountOnly><Outlet /></CompanyAccountOnly>,
        children: [{ path: 'companies/new', lazy: page(() => import('@/pages/companies/RegisterCompanyPage'), 'RegisterCompanyPage') }],
      },
      { path: 'invitations', lazy: page(() => import('@/pages/invitations/MyInvitationsPage'), 'MyInvitationsPage') },
      { path: 'invitations/accept', lazy: page(() => import('@/pages/invitations/AcceptInvitationPage'), 'AcceptInvitationPage') },
      // SaniGest owners: it does not depend on any company. Without the role it answers "Página no encontrada".
      {
        path: 'platform',
        lazy: page(() => import('@/layouts/PlatformArea'), 'PlatformArea'),
        children: [{
          errorElement: <PageError />,
          children: [
            { index: true, element: <Navigate to="/platform/summary" replace /> },
            { path: 'summary', lazy: page(() => import('@/pages/platform/PlatformSummaryPage'), 'PlatformSummaryPage') },
            { path: 'companies', lazy: page(() => import('@/pages/platform/PlatformCompaniesPage'), 'PlatformCompaniesPage') },
            { path: 'companies/:companyId', lazy: page(() => import('@/pages/platform/PlatformCompanyPage'), 'PlatformCompanyRoute') },
            { path: 'subscriptions', lazy: page(() => import('@/pages/platform/PlatformSubscriptionsPage'), 'PlatformSubscriptionsPage') },
            { path: 'accesses', lazy: page(() => import('@/pages/platform/PlatformAccessesPage'), 'PlatformAccessesPage') },
          ],
        }],
      },
      // Accountant of two or more companies: it does not depend on the active one either. Whoever is not one goes back to the
      // welcome page.
      {
        path: 'clients',
        lazy: page(() => import('@/layouts/ClientsArea'), 'ClientsArea'),
        children: [{ index: true, errorElement: <PageError />, lazy: page(() => import('@/pages/clients/ClientsPage'), 'ClientsPage') }],
      },
      // With an active company: AppLayout. (AuthLayout: only what comes before the session, in SessionGate.)
      {
        element: <RequireCompany />,
        children: [
          // Last step of the registration: with the company already active, but still outside the menu.
          { path: 'companies/plan', lazy: page(() => import('@/pages/subscription/ChoosePlanPage'), 'ChoosePlanPage') },
          {
            element: <AppLayout />,
            children: [{
              // A screen that fails leaves the menu in place.
              errorElement: <PageError />,
              children: [
                { path: 'profile', lazy: page(() => import('@/pages/profile/ProfilePage'), 'ProfilePage') },
                {
                  path: 'team',
                  element: (
                    <RequireAnyPermission permissions={['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ']}><Outlet /></RequireAnyPermission>
                  ),
                  children: [{
                    lazy: page(() => import('@/pages/team/TeamPage'), 'TeamPage'),
                    children: [
                      { index: true, lazy: page(() => import('@/pages/team/TeamPage'), 'TeamIndexRedirect') },
                      { path: 'company', lazy: page(() => import('@/components/team/CompanyTab'), 'CompanyTab', 'COMPANY_READ') },
                      // Behind VITE_FEATURE_COMPANY_SETTINGS: with the flag off it answers "Página no encontrada".
                      { path: 'settings', lazy: page(() => import('@/components/company-settings/CompanySettingsTab'), 'CompanySettingsRoute') },
                      { path: 'receipts', lazy: page(() => import('@/components/fiscal-sequences/FiscalSequencesTab'), 'FiscalSequencesTab', ['COMPANY_SETTINGS_READ', 'DGII_MODULES']) },
                      { path: 'subscription', lazy: page(() => import('@/components/subscription/SubscriptionTab'), 'SubscriptionTab', 'SUBSCRIPTION_READ') },
                      { path: 'members', lazy: page(() => import('@/components/team/MembersTab'), 'MembersTab', 'MEMBERS_READ') },
                      { path: 'invitations', lazy: page(() => import('@/components/team/InvitationsTab'), 'InvitationsTab', 'INVITATIONS_READ') },
                    ],
                  }],
                },
                // Behind VITE_FEATURE_CUSTOMERS, except creation and import. `new` and `import` are fixed segments: they always win over `:customerId`.
                { path: 'customers', lazy: page(() => import('@/pages/customers/CustomersListPage'), 'CustomersListRoute') },
                { path: 'customers/new', lazy: page(() => import('@/pages/customers/NewCustomerPage'), 'NewCustomerPage', 'CUSTOMERS_CREATE') },
                { path: 'customers/import', lazy: page(() => import('@/pages/customers/ImportCustomersPage'), 'ImportCustomersPage', 'CUSTOMERS_CREATE') },
                { path: 'customers/:customerId', lazy: page(() => import('@/pages/customers/CustomerDetailPage'), 'CustomerDetailRoute') },
                { path: 'customers/:customerId/edit', lazy: page(() => import('@/pages/customers/EditCustomerPage'), 'EditCustomerRoute') },
                // Behind VITE_FEATURE_SUPPLIERS: with the flag off it answers "Página no encontrada".
                { path: 'suppliers', lazy: page(() => import('@/pages/suppliers/SuppliersListPage'), 'SuppliersListRoute') },
                { path: 'suppliers/new', lazy: page(() => import('@/pages/suppliers/NewSupplierPage'), 'SuppliersRoute') },
                { path: 'suppliers/import', lazy: page(() => import('@/pages/suppliers/ImportSuppliersPage'), 'ImportSuppliersRoute') },
                { path: 'suppliers/:supplierId', lazy: page(() => import('@/pages/suppliers/SupplierDetailPage'), 'SupplierDetailRoute') },
                { path: 'suppliers/:supplierId/edit', lazy: page(() => import('@/pages/suppliers/EditSupplierPage'), 'EditSupplierRoute') },
                // Behind VITE_FEATURE_PRODUCTS: with the flag off it answers "Página no encontrada".
                { path: 'inventory', lazy: page(() => import('@/pages/inventory/StockLevelsPage'), 'StockLevelsRoute') },
                { path: 'inventory/lots', lazy: page(() => import('@/pages/inventory/LotsPage'), 'LotsRoute') },
                { path: 'inventory/serials', lazy: page(() => import('@/pages/inventory/SerialsPage'), 'SerialsRoute') },
                { path: 'inventory/warehouses', lazy: page(() => import('@/pages/inventory/WarehousesPage'), 'WarehousesRoute') },
                { path: 'inventory/warehouses/:warehouseId', lazy: page(() => import('@/pages/inventory/WarehousePage'), 'WarehouseRoute') },
                { path: 'inventory/transfers', lazy: page(() => import('@/pages/inventory/TransfersPage'), 'TransfersRoute') },
                { path: 'inventory/transfers/new', lazy: page(() => import('@/pages/inventory/TransferFormPage'), 'NewTransferRoute') },
                { path: 'inventory/transfers/:transferId', lazy: page(() => import('@/pages/inventory/TransferDetailPage'), 'TransferDetailRoute') },
                { path: 'inventory/transfers/:transferId/edit', lazy: page(() => import('@/pages/inventory/TransferFormPage'), 'EditTransferRoute') },
                { path: 'products', lazy: page(() => import('@/pages/products/ProductsListPage'), 'ProductsListRoute') },
                { path: 'products/new', lazy: page(() => import('@/pages/products/NewProductPage'), 'NewProductRoute') },
                { path: 'products/count', lazy: page(() => import('@/pages/inventory/StockCountPage'), 'StockCountRoute') },
                { path: 'products/import', lazy: page(() => import('@/pages/products/ImportProductsPage'), 'ImportProductsRoute') },
                { path: 'products/:productId', lazy: page(() => import('@/pages/products/ProductDetailPage'), 'ProductDetailRoute') },
                { path: 'products/:productId/edit', lazy: page(() => import('@/pages/products/EditProductPage'), 'EditProductRoute') },
                // Behind VITE_FEATURE_PURCHASES: with the flag off it answers "Página no encontrada".
                { path: 'purchases', lazy: page(() => import('@/pages/purchases/PurchasesListPage'), 'PurchasesListRoute') },
                { path: 'purchases/new', lazy: page(() => import('@/pages/purchases/NewPurchasePage'), 'NewPurchaseRoute') },
                { path: 'purchases/received', lazy: page(() => import('@/pages/purchases/ReceivedInvoicesListPage'), 'ReceivedInvoicesRoute') },
                { path: 'purchases/received/:receivedId', lazy: page(() => import('@/pages/purchases/ReceivedInvoicePage'), 'ReceivedInvoiceRoute') },
                { path: 'purchases/:purchaseId', lazy: page(() => import('@/pages/purchases/PurchaseDetailPage'), 'PurchaseDetailRoute') },
                { path: 'purchases/:purchaseId/edit', lazy: page(() => import('@/pages/purchases/EditPurchasePage'), 'EditPurchaseRoute') },
                // Behind VITE_FEATURE_DASHBOARD and REPORTS_READ: with the flag off it answers "Página no encontrada".
                { path: 'dashboard', lazy: page(() => import('@/pages/dashboard/DashboardPage'), 'DashboardRoute') },
                // Behind VITE_FEATURE_SALES and SALES_READ: with the flag off it answers "Página no encontrada".
                { path: 'sales', lazy: page(() => import('@/pages/sales/SalesListPage'), 'SalesListRoute') },
                { path: 'sales/:invoiceId', lazy: page(() => import('@/pages/sales/SaleDetailPage'), 'SaleDetailRoute') },
                // Behind VITE_FEATURE_INVOICES: with the flag off it answers "Página no encontrada".
                { path: 'pos', lazy: page(() => import('@/pages/pos/PointOfSalePage'), 'PointOfSaleRoute') },
                { path: 'invoices', lazy: page(() => import('@/pages/invoices/InvoicesListPage'), 'InvoicesListRoute') },
                { path: 'invoices/new', lazy: page(() => import('@/pages/invoices/NewInvoicePage'), 'NewInvoiceRoute') },
                { path: 'invoices/quotes', lazy: page(() => import('@/pages/quotes/QuotesListPage'), 'QuotesListRoute') },
                { path: 'invoices/quotes/new', lazy: page(() => import('@/pages/quotes/NewQuotePage'), 'NewQuoteRoute') },
                { path: 'invoices/quotes/:quoteId', lazy: page(() => import('@/pages/quotes/QuoteDetailPage'), 'QuoteDetailRoute') },
                { path: 'invoices/quotes/:quoteId/edit', lazy: page(() => import('@/pages/quotes/EditQuotePage'), 'EditQuoteRoute') },
                { path: 'invoices/recurring', lazy: page(() => import('@/pages/recurring-invoices/RecurringListPage'), 'RecurringListRoute') },
                { path: 'invoices/recurring/new', lazy: page(() => import('@/pages/recurring-invoices/NewRecurringPage'), 'NewRecurringRoute') },
                { path: 'invoices/recurring/:recurringId', lazy: page(() => import('@/pages/recurring-invoices/RecurringDetailPage'), 'RecurringDetailRoute') },
                { path: 'invoices/recurring/:recurringId/edit', lazy: page(() => import('@/pages/recurring-invoices/EditRecurringPage'), 'EditRecurringRoute') },
                { path: 'invoices/:invoiceId', lazy: page(() => import('@/pages/invoices/InvoiceDetailPage'), 'InvoiceDetailRoute') },
                { path: 'invoices/:invoiceId/edit', lazy: page(() => import('@/pages/invoices/EditInvoicePage'), 'EditInvoiceRoute') },
                { path: 'invoices/:invoiceId/credit-notes/:noteId', lazy: page(() => import('@/pages/invoices/CreditNotePage'), 'CreditNoteRoute') },
                // Behind VITE_FEATURE_RECEIVABLES: with the flag off it answers "Página no encontrada".
                { path: 'receivables', lazy: page(() => import('@/pages/receivables/ReceivablesListPage'), 'ReceivablesListRoute') },
                { path: 'receivables/by-customer', lazy: page(() => import('@/pages/receivables/ReceivablesAgingPage'), 'ReceivablesAgingRoute') },
                { path: 'receivables/import', lazy: page(() => import('@/pages/receivables/ImportReceivablesPage'), 'ImportReceivablesRoute') },
                { path: 'receivables/:invoiceId', lazy: page(() => import('@/pages/receivables/ReceivableDetailPage'), 'ReceivableDetailRoute') },
                // Behind VITE_FEATURE_PAYABLES: with the flag off it answers "Página no encontrada".
                { path: 'payables', lazy: page(() => import('@/pages/payables/PayablesListPage'), 'PayablesListRoute') },
                { path: 'payables/by-supplier', lazy: page(() => import('@/pages/payables/PayablesAgingPage'), 'PayablesAgingRoute') },
                { path: 'payables/import', lazy: page(() => import('@/pages/payables/ImportPayablesPage'), 'ImportPayablesRoute') },
                { path: 'payables/:purchaseId', lazy: page(() => import('@/pages/payables/PayableDetailPage'), 'PayableDetailRoute') },
                // Behind VITE_FEATURE_MOVEMENTS and FINANCE_READ: with the flag off it answers "Página no encontrada".
                { path: 'movements', lazy: page(() => import('@/pages/movements/MovementsPage'), 'MovementsRoute') },
                { path: 'movements/reconciliation', lazy: page(() => import('@/pages/reconciliation/ReconciliationPage'), 'ReconciliationRoute') },
                { path: 'movements/reconciliation/import', lazy: page(() => import('@/pages/reconciliation/ImportStatementPage'), 'ImportStatementRoute') },
                // Behind VITE_FEATURE_REPORTS, REPORTS_READ and FINANCE_READ. Each report has its URL.
                { path: 'reports', lazy: page(() => import('@/pages/reports/ReportsPage'), 'ReportsIndexRoute') },
                { path: 'reports/income-statement', lazy: page(() => import('@/pages/reports/ReportsPage'), 'ReportsRoute') },
                { path: 'reports/cash-flow', lazy: page(() => import('@/pages/reports/ReportsPage'), 'ReportsRoute') },
                { path: 'reports/month-closing', lazy: page(() => import('@/pages/reports/ReportsPage'), 'ReportsRoute') },
                // Also PURCHASES_READ and EXPENSES_READ.
                { path: 'reports/606', lazy: page(() => import('@/pages/reports/ReportsPage'), 'Report606Route') },
                // Also INVOICES_READ and PAYMENTS_READ.
                { path: 'reports/607', lazy: page(() => import('@/pages/reports/ReportsPage'), 'SalesFormatRoute') },
                { path: 'reports/608', lazy: page(() => import('@/pages/reports/ReportsPage'), 'SalesFormatRoute') },
                // The permissions of the 606 and the 607.
                { path: 'reports/it1', lazy: page(() => import('@/pages/reports/ReportsPage'), 'It1Route') },
                // Behind VITE_FEATURE_CASH: with the flag off it answers "Página no encontrada".
                { path: 'cash', lazy: page(() => import('@/pages/cash/CashPage'), 'CashRoute') },
                { path: 'cash/sessions', lazy: page(() => import('@/pages/cash/CashSessionsPage'), 'CashSessionsRoute') },
                { path: 'cash/sessions/:sessionId', lazy: page(() => import('@/pages/cash/CashSessionDetailPage'), 'CashSessionDetailRoute') },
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
