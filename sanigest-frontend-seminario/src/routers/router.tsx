import { createBrowserRouter, Navigate, Outlet, type RouteObject } from 'react-router'
import { SessionGate } from './SessionGate'
import { AppLayout } from '@/layouts/AppLayout'
import { NotFoundPage } from '@/components/common/StatusPages'
import { NavigationProgress } from '@/layouts/NavigationProgress'
import { LoadingScreen } from '@/components/ui'
import { CompanyAccountOnly, RequireAnyPermission, RequireCompany, RequireModule, RootRedirect } from './routeGuards'
import { lazyPage } from './lazyPage'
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
      { path: 'welcome', lazy: lazyPage(() => import('@/pages/onboarding/WelcomePage'), 'WelcomePage') },
      {
        element: <CompanyAccountOnly><Outlet /></CompanyAccountOnly>,
        children: [{ path: 'companies/new', lazy: lazyPage(() => import('@/pages/companies/RegisterCompanyPage'), 'RegisterCompanyPage') }],
      },
      { path: 'invitations', lazy: lazyPage(() => import('@/pages/invitations/MyInvitationsPage'), 'MyInvitationsPage') },
      { path: 'invitations/accept', lazy: lazyPage(() => import('@/pages/invitations/AcceptInvitationPage'), 'AcceptInvitationPage') },
      // SaniGest owners: it does not depend on any company. Without the role it answers "Página no encontrada".
      {
        path: 'platform',
        lazy: lazyPage(() => import('@/layouts/PlatformArea'), 'PlatformArea'),
        children: [{
          errorElement: <PageError />,
          children: [
            { index: true, element: <Navigate to="/platform/summary" replace /> },
            { path: 'summary', lazy: lazyPage(() => import('@/pages/platform/PlatformSummaryPage'), 'PlatformSummaryPage') },
            { path: 'companies', lazy: lazyPage(() => import('@/pages/platform/PlatformCompaniesPage'), 'PlatformCompaniesPage') },
            { path: 'companies/:companyId', lazy: lazyPage(() => import('@/pages/platform/PlatformCompanyPage'), 'PlatformCompanyRoute') },
            { path: 'subscriptions', lazy: lazyPage(() => import('@/pages/platform/PlatformSubscriptionsPage'), 'PlatformSubscriptionsPage') },
            { path: 'accesses', lazy: lazyPage(() => import('@/pages/platform/PlatformAccessesPage'), 'PlatformAccessesPage') },
          ],
        }],
      },
      // Accountant of two or more companies: it does not depend on the active one either. Whoever is not one goes back to the
      // welcome page.
      {
        path: 'clients',
        lazy: lazyPage(() => import('@/layouts/ClientsArea'), 'ClientsArea'),
        children: [{ index: true, errorElement: <PageError />, lazy: lazyPage(() => import('@/pages/clients/ClientsPage'), 'ClientsPage') }],
      },
      // With an active company: AppLayout. (AuthLayout: only what comes before the session, in SessionGate.)
      {
        element: <RequireCompany />,
        children: [
          // Last step of the registration: with the company already active, but still outside the menu.
          { path: 'companies/plan', lazy: lazyPage(() => import('@/pages/subscription/ChoosePlanPage'), 'ChoosePlanPage') },
          {
            element: <AppLayout />,
            children: [{
              // A screen that fails leaves the menu in place.
              errorElement: <PageError />,
              children: [
                { path: 'profile', lazy: lazyPage(() => import('@/pages/profile/ProfilePage'), 'ProfilePage') },
                {
                  path: 'team',
                  element: (
                    <RequireAnyPermission permissions={['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ']}><Outlet /></RequireAnyPermission>
                  ),
                  children: [{
                    lazy: lazyPage(() => import('@/pages/team/TeamPage'), 'TeamPage'),
                    children: [
                      { index: true, lazy: lazyPage(() => import('@/pages/team/TeamPage'), 'TeamIndexRedirect') },
                      { path: 'company', lazy: lazyPage(() => import('@/components/team/CompanyTab'), 'CompanyTab', 'COMPANY_READ') },
                      // Behind VITE_FEATURE_COMPANY_SETTINGS: with the flag off it answers "Página no encontrada".
                      { path: 'settings', lazy: lazyPage(() => import('@/components/company-settings/CompanySettingsTab'), 'CompanySettingsRoute') },
                      { path: 'modules', lazy: lazyPage(() => import('@/components/team/ModulesTab'), 'ModulesTab', 'COMPANY_SETTINGS_READ') },
                      { path: 'receipts', lazy: lazyPage(() => import('@/components/fiscal-sequences/FiscalSequencesTab'), 'FiscalSequencesTab', ['COMPANY_SETTINGS_READ', 'DGII_MODULES']) },
                      { path: 'subscription', lazy: lazyPage(() => import('@/components/subscription/SubscriptionTab'), 'SubscriptionTab', 'SUBSCRIPTION_READ') },
                      { path: 'members', lazy: lazyPage(() => import('@/components/team/MembersTab'), 'MembersTab', 'MEMBERS_READ') },
                      { path: 'invitations', lazy: lazyPage(() => import('@/components/team/InvitationsTab'), 'InvitationsTab', 'INVITATIONS_READ') },
                      { path: 'audit', lazy: lazyPage(() => import('@/components/audit/AuditTab'), 'AuditTab', 'AUDIT_READ') },
                    ],
                  }],
                },
                // Behind VITE_FEATURE_CUSTOMERS, except creation and import. `new` and `import` are fixed segments: they always win over `:customerId`.
                { path: 'customers', lazy: lazyPage(() => import('@/pages/customers/CustomersListPage'), 'CustomersListRoute') },
                { path: 'customers/new', lazy: lazyPage(() => import('@/pages/customers/NewCustomerPage'), 'NewCustomerPage', 'CUSTOMERS_CREATE') },
                { path: 'customers/import', lazy: lazyPage(() => import('@/pages/customers/ImportCustomersPage'), 'ImportCustomersPage', 'CUSTOMERS_CREATE') },
                { path: 'customers/:customerId', lazy: lazyPage(() => import('@/pages/customers/CustomerDetailPage'), 'CustomerDetailRoute') },
                { path: 'customers/:customerId/edit', lazy: lazyPage(() => import('@/pages/customers/EditCustomerPage'), 'EditCustomerRoute') },
                // Behind VITE_FEATURE_SUPPLIERS: with the flag off it answers "Página no encontrada".
                { path: 'suppliers', lazy: lazyPage(() => import('@/pages/suppliers/SuppliersListPage'), 'SuppliersListRoute') },
                { path: 'suppliers/new', lazy: lazyPage(() => import('@/pages/suppliers/NewSupplierPage'), 'SuppliersRoute') },
                { path: 'suppliers/import', lazy: lazyPage(() => import('@/pages/suppliers/ImportSuppliersPage'), 'ImportSuppliersRoute') },
                { path: 'suppliers/:supplierId', lazy: lazyPage(() => import('@/pages/suppliers/SupplierDetailPage'), 'SupplierDetailRoute') },
                { path: 'suppliers/:supplierId/edit', lazy: lazyPage(() => import('@/pages/suppliers/EditSupplierPage'), 'EditSupplierRoute') },
                // Behind VITE_FEATURE_PRODUCTS: with the flag off it answers "Página no encontrada".
                { path: 'inventory', lazy: lazyPage(() => import('@/pages/inventory/StockLevelsPage'), 'StockLevelsRoute') },
                { path: 'inventory/lots', lazy: lazyPage(() => import('@/pages/inventory/LotsPage'), 'LotsRoute') },
                { path: 'inventory/serials', lazy: lazyPage(() => import('@/pages/inventory/SerialsPage'), 'SerialsRoute') },
                {
                  element: <RequireModule module="WAREHOUSES" />,
                  children: [
                    { path: 'inventory/warehouses', lazy: lazyPage(() => import('@/pages/inventory/WarehousesPage'), 'WarehousesRoute') },
                    { path: 'inventory/warehouses/:warehouseId', lazy: lazyPage(() => import('@/pages/inventory/WarehousePage'), 'WarehouseRoute') },
                    { path: 'inventory/transfers', lazy: lazyPage(() => import('@/pages/inventory/TransfersPage'), 'TransfersRoute') },
                    { path: 'inventory/transfers/new', lazy: lazyPage(() => import('@/pages/inventory/TransferFormPage'), 'NewTransferRoute') },
                    { path: 'inventory/transfers/:transferId', lazy: lazyPage(() => import('@/pages/inventory/TransferDetailPage'), 'TransferDetailRoute') },
                    { path: 'inventory/transfers/:transferId/edit', lazy: lazyPage(() => import('@/pages/inventory/TransferFormPage'), 'EditTransferRoute') },
                  ],
                },
                { path: 'products', lazy: lazyPage(() => import('@/pages/products/ProductsListPage'), 'ProductsListRoute') },
                { path: 'products/new', lazy: lazyPage(() => import('@/pages/products/NewProductPage'), 'NewProductRoute') },
                { path: 'products/count', lazy: lazyPage(() => import('@/pages/inventory/StockCountPage'), 'StockCountRoute') },
                { path: 'products/import', lazy: lazyPage(() => import('@/pages/products/ImportProductsPage'), 'ImportProductsRoute') },
                { path: 'products/categories', lazy: lazyPage(() => import('@/pages/products/CategoriesPage'), 'CategoriesRoute') },
                { path: 'products/price-lists', lazy: lazyPage(() => import('@/pages/products/PriceListsPage'), 'PriceListsRoute') },
                { path: 'products/price-lists/new', lazy: lazyPage(() => import('@/pages/products/PriceListPage'), 'NewPriceListRoute') },
                { path: 'products/price-lists/:priceListId', lazy: lazyPage(() => import('@/pages/products/PriceListPage'), 'PriceListRoute') },
                { path: 'products/price-lists/:priceListId/import', lazy: lazyPage(() => import('@/pages/products/ImportPriceListPage'), 'ImportPriceListRoute') },
                { path: 'products/:productId', lazy: lazyPage(() => import('@/pages/products/ProductDetailPage'), 'ProductDetailRoute') },
                { path: 'products/:productId/variants/new', lazy: lazyPage(() => import('@/pages/products/NewVariantsPage'), 'NewVariantsRoute') },
                { path: 'products/:productId/edit', lazy: lazyPage(() => import('@/pages/products/EditProductPage'), 'EditProductRoute') },
                // Behind VITE_FEATURE_PURCHASES: with the flag off it answers "Página no encontrada".
                { path: 'purchases', lazy: lazyPage(() => import('@/pages/purchases/PurchasesListPage'), 'PurchasesListRoute') },
                { path: 'purchases/new', lazy: lazyPage(() => import('@/pages/purchases/NewPurchasePage'), 'NewPurchaseRoute') },
                { path: 'purchases/received', lazy: lazyPage(() => import('@/pages/purchases/ReceivedInvoicesListPage'), 'ReceivedInvoicesRoute') },
                { path: 'purchases/received/:receivedId', lazy: lazyPage(() => import('@/pages/purchases/ReceivedInvoicePage'), 'ReceivedInvoiceRoute') },
                { path: 'purchases/:purchaseId', lazy: lazyPage(() => import('@/pages/purchases/PurchaseDetailPage'), 'PurchaseDetailRoute') },
                { path: 'purchases/:purchaseId/edit', lazy: lazyPage(() => import('@/pages/purchases/EditPurchasePage'), 'EditPurchaseRoute') },
                // Behind VITE_FEATURE_DASHBOARD and REPORTS_READ: with the flag off it answers "Página no encontrada".
                { path: 'dashboard', lazy: lazyPage(() => import('@/pages/dashboard/DashboardPage'), 'DashboardRoute') },
                // Behind VITE_FEATURE_SALES and SALES_READ: with the flag off it answers "Página no encontrada".
                { path: 'sales', lazy: lazyPage(() => import('@/pages/sales/SalesListPage'), 'SalesListRoute') },
                { path: 'sales/:invoiceId', lazy: lazyPage(() => import('@/pages/sales/SaleDetailPage'), 'SaleDetailRoute') },
                // Behind VITE_FEATURE_INVOICES: with the flag off it answers "Página no encontrada".
                {
                  element: <RequireModule module="POS" />,
                  children: [{ path: 'pos', lazy: lazyPage(() => import('@/pages/pos/PointOfSalePage'), 'PointOfSaleRoute') }],
                },
                { path: 'invoices', lazy: lazyPage(() => import('@/pages/invoices/InvoicesListPage'), 'InvoicesListRoute') },
                { path: 'invoices/new', lazy: lazyPage(() => import('@/pages/invoices/NewInvoicePage'), 'NewInvoiceRoute') },
                { path: 'invoices/quotes', lazy: lazyPage(() => import('@/pages/quotes/QuotesListPage'), 'QuotesListRoute') },
                { path: 'invoices/quotes/new', lazy: lazyPage(() => import('@/pages/quotes/NewQuotePage'), 'NewQuoteRoute') },
                { path: 'invoices/quotes/:quoteId', lazy: lazyPage(() => import('@/pages/quotes/QuoteDetailPage'), 'QuoteDetailRoute') },
                { path: 'invoices/quotes/:quoteId/edit', lazy: lazyPage(() => import('@/pages/quotes/EditQuotePage'), 'EditQuoteRoute') },
                { path: 'invoices/recurring', lazy: lazyPage(() => import('@/pages/recurring-invoices/RecurringListPage'), 'RecurringListRoute') },
                { path: 'invoices/recurring/new', lazy: lazyPage(() => import('@/pages/recurring-invoices/NewRecurringPage'), 'NewRecurringRoute') },
                { path: 'invoices/recurring/:recurringId', lazy: lazyPage(() => import('@/pages/recurring-invoices/RecurringDetailPage'), 'RecurringDetailRoute') },
                { path: 'invoices/recurring/:recurringId/edit', lazy: lazyPage(() => import('@/pages/recurring-invoices/EditRecurringPage'), 'EditRecurringRoute') },
                { path: 'invoices/:invoiceId', lazy: lazyPage(() => import('@/pages/invoices/InvoiceDetailPage'), 'InvoiceDetailRoute') },
                { path: 'invoices/:invoiceId/edit', lazy: lazyPage(() => import('@/pages/invoices/EditInvoicePage'), 'EditInvoiceRoute') },
                { path: 'invoices/:invoiceId/credit-notes/:noteId', lazy: lazyPage(() => import('@/pages/invoices/CreditNotePage'), 'CreditNoteRoute') },
                // Behind VITE_FEATURE_RECEIVABLES: with the flag off it answers "Página no encontrada".
                { path: 'receivables', lazy: lazyPage(() => import('@/pages/receivables/ReceivablesListPage'), 'ReceivablesListRoute') },
                { path: 'receivables/by-customer', lazy: lazyPage(() => import('@/pages/receivables/ReceivablesAgingPage'), 'ReceivablesAgingRoute') },
                { path: 'receivables/import', lazy: lazyPage(() => import('@/pages/receivables/ImportReceivablesPage'), 'ImportReceivablesRoute') },
                { path: 'receivables/:invoiceId', lazy: lazyPage(() => import('@/pages/receivables/ReceivableDetailPage'), 'ReceivableDetailRoute') },
                // Behind VITE_FEATURE_PAYABLES: with the flag off it answers "Página no encontrada".
                { path: 'payables', lazy: lazyPage(() => import('@/pages/payables/PayablesListPage'), 'PayablesListRoute') },
                { path: 'payables/by-supplier', lazy: lazyPage(() => import('@/pages/payables/PayablesAgingPage'), 'PayablesAgingRoute') },
                { path: 'payables/import', lazy: lazyPage(() => import('@/pages/payables/ImportPayablesPage'), 'ImportPayablesRoute') },
                { path: 'payables/:purchaseId', lazy: lazyPage(() => import('@/pages/payables/PayableDetailPage'), 'PayableDetailRoute') },
                // Behind VITE_FEATURE_MOVEMENTS and FINANCE_READ: with the flag off it answers "Página no encontrada".
                { path: 'movements', lazy: lazyPage(() => import('@/pages/movements/MovementsPage'), 'MovementsRoute') },
                { path: 'movements/reconciliation', lazy: lazyPage(() => import('@/pages/reconciliation/ReconciliationPage'), 'ReconciliationRoute') },
                { path: 'movements/reconciliation/import', lazy: lazyPage(() => import('@/pages/reconciliation/ImportStatementPage'), 'ImportStatementRoute') },
                // Behind VITE_FEATURE_REPORTS, REPORTS_READ and FINANCE_READ. Each report has its URL.
                { path: 'reports', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'ReportsIndexRoute') },
                { path: 'reports/income-statement', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'ReportsRoute') },
                { path: 'reports/cash-flow', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'ReportsRoute') },
                { path: 'reports/month-closing', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'ReportsRoute') },
                // Also PURCHASES_READ and EXPENSES_READ.
                { path: 'reports/606', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'Report606Route') },
                // Also INVOICES_READ and PAYMENTS_READ.
                { path: 'reports/607', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'SalesFormatRoute') },
                { path: 'reports/608', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'SalesFormatRoute') },
                // The permissions of the 606 and the 607.
                { path: 'reports/it1', lazy: lazyPage(() => import('@/pages/reports/ReportsPage'), 'It1Route') },
                // Behind VITE_FEATURE_CASH: with the flag off it answers "Página no encontrada".
                { path: 'cash', lazy: lazyPage(() => import('@/pages/cash/CashPage'), 'CashRoute') },
                { path: 'cash/sessions', lazy: lazyPage(() => import('@/pages/cash/CashSessionsPage'), 'CashSessionsRoute') },
                { path: 'cash/sessions/:sessionId', lazy: lazyPage(() => import('@/pages/cash/CashSessionDetailPage'), 'CashSessionDetailRoute') },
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
