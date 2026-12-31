import { createBrowserRouter, Navigate, Outlet, type RouteObject } from 'react-router'
import { SessionGate } from '@/features/session/SessionGate'
import { RegisterCompanyPage } from '@/features/companies/RegisterCompanyPage'
import { CustomerDetailRoute } from '@/features/customers/CustomerDetailPage'
import { CustomersListRoute } from '@/features/customers/CustomersListPage'
import { EditCustomerRoute } from '@/features/customers/EditCustomerPage'
import { ImportCustomersPage } from '@/features/customers/ImportCustomersPage'
import { NewCustomerPage } from '@/features/customers/NewCustomerPage'
import { EditSupplierRoute } from '@/features/suppliers/EditSupplierPage'
import { SuppliersRoute } from '@/features/suppliers/NewSupplierPage'
import { ImportSuppliersRoute } from '@/features/suppliers/ImportSuppliersPage'
import { SupplierDetailRoute } from '@/features/suppliers/SupplierDetailPage'
import { SuppliersListRoute } from '@/features/suppliers/SuppliersListPage'
import { LotsRoute } from '@/features/inventory/LotsPage'
import { StockLevelsRoute } from '@/features/inventory/StockLevelsPage'
import { TransferDetailRoute } from '@/features/inventory/TransferDetailPage'
import { EditTransferRoute, NewTransferRoute } from '@/features/inventory/TransferFormPage'
import { TransfersRoute } from '@/features/inventory/TransfersPage'
import { WarehouseRoute } from '@/features/inventory/WarehousePage'
import { WarehousesRoute } from '@/features/inventory/WarehousesPage'
import { EditProductRoute } from '@/features/products/EditProductPage'
import { ImportPayablesRoute } from '@/features/payables/ImportPayablesPage'
import { ImportReceivablesRoute } from '@/features/receivables/ImportReceivablesPage'
import { ImportProductsRoute } from '@/features/products/ImportProductsPage'
import { NewProductRoute } from '@/features/products/NewProductPage'
import { ProductDetailRoute } from '@/features/products/ProductDetailPage'
import { ProductsListRoute } from '@/features/products/ProductsListPage'
import { StockCountRoute } from '@/features/products/StockCountPage'
import { EditPurchaseRoute } from '@/features/purchases/EditPurchasePage'
import { NewPurchaseRoute } from '@/features/purchases/NewPurchasePage'
import { PurchaseDetailRoute } from '@/features/purchases/PurchaseDetailPage'
import { PurchasesListRoute } from '@/features/purchases/PurchasesListPage'
import { ReceivedInvoiceRoute } from '@/features/purchases/received/ReceivedInvoicePage'
import { ReceivedInvoicesRoute } from '@/features/purchases/received/ReceivedInvoicesListPage'
import { CreditNoteRoute } from '@/features/invoices/CreditNotePage'
import { EditInvoiceRoute } from '@/features/invoices/EditInvoicePage'
import { InvoiceDetailRoute } from '@/features/invoices/InvoiceDetailPage'
import { InvoicesListRoute } from '@/features/invoices/InvoicesListPage'
import { NewInvoiceRoute } from '@/features/invoices/NewInvoicePage'
import { EditQuoteRoute } from '@/features/quotes/EditQuotePage'
import { NewQuoteRoute } from '@/features/quotes/NewQuotePage'
import { QuoteDetailRoute } from '@/features/quotes/QuoteDetailPage'
import { QuotesListRoute } from '@/features/quotes/QuotesListPage'
import { EditRecurringRoute } from '@/features/recurring-invoices/EditRecurringPage'
import { NewRecurringRoute } from '@/features/recurring-invoices/NewRecurringPage'
import { RecurringDetailRoute } from '@/features/recurring-invoices/RecurringDetailPage'
import { RecurringListRoute } from '@/features/recurring-invoices/RecurringListPage'
import { ClientsArea } from '@/features/clients/ClientsArea'
import { ClientsPage } from '@/features/clients/ClientsPage'
import { DashboardRoute } from '@/features/dashboard/DashboardPage'
import { It1Route, Report606Route, ReportsIndexRoute, ReportsRoute, SalesFormatRoute } from '@/features/reports/ReportsPage'
import { SaleDetailRoute } from '@/features/sales/SaleDetailPage'
import { SalesListRoute } from '@/features/sales/SalesListPage'
import { PointOfSaleRoute } from '@/features/pos/PointOfSalePage'
import { CashRoute } from '@/features/cash/CashPage'
import { CashSessionDetailRoute } from '@/features/cash/CashSessionDetailPage'
import { CashSessionsRoute } from '@/features/cash/CashSessionsPage'
import { MovementsRoute } from '@/features/movements/MovementsPage'
import { ImportStatementRoute } from '@/features/reconciliation/ImportStatementPage'
import { ReconciliationRoute } from '@/features/reconciliation/ReconciliationPage'
import { PayableDetailRoute } from '@/features/payables/PayableDetailPage'
import { PayablesAgingRoute } from '@/features/payables/PayablesAgingPage'
import { PayablesListRoute } from '@/features/payables/PayablesListPage'
import { ReceivableDetailRoute } from '@/features/receivables/ReceivableDetailPage'
import { ReceivablesAgingRoute } from '@/features/receivables/ReceivablesAgingPage'
import { ReceivablesListRoute } from '@/features/receivables/ReceivablesListPage'
import { AcceptInvitationPage } from '@/features/invitations/AcceptInvitationPage'
import { MyInvitationsPage } from '@/features/invitations/MyInvitationsPage'
import { WelcomePage } from '@/features/onboarding/WelcomePage'
import { CompanySettingsRoute } from '@/features/company-settings/CompanySettingsTab'
import { SubscriptionTab } from '@/features/subscription/SubscriptionTab'
import { ProfilePage } from '@/features/profile/ProfilePage'
import { FiscalSequencesTab } from '@/features/fiscal-sequences/FiscalSequencesTab'
import { CompanyTab } from '@/features/team/CompanyTab'
import { InvitationsTab } from '@/features/team/InvitationsTab'
import { MembersTab } from '@/features/team/MembersTab'
import { ChoosePlanPage } from '@/features/subscription/ChoosePlanPage'
import { TeamIndexRedirect, TeamPage } from '@/features/team/TeamPage'
import { PlatformAccessesPage } from '@/features/platform/PlatformAccessesPage'
import { PlatformArea } from '@/features/platform/PlatformArea'
import { PlatformCompaniesPage } from '@/features/platform/PlatformCompaniesPage'
import { PlatformCompanyRoute } from '@/features/platform/PlatformCompanyPage'
import { PlatformSubscriptionsPage } from '@/features/platform/PlatformSubscriptionsPage'
import { PlatformSummaryPage } from '@/features/platform/PlatformSummaryPage'
import { AppLayout } from '@/layouts/AppLayout'
import { NotFoundPage } from '@/pages/pages'
import { CompanyAccountOnly, RequireAnyPermission, RequireCompany, RequirePermission, RootRedirect } from './guards'

/** Exported so that the tests can mount them with `createMemoryRouter`. */
export const routes: RouteObject[] = [
  {
    element: <SessionGate><Outlet /></SessionGate>,
    children: [
      { index: true, element: <RootRedirect /> },
      // Onboarding: OnboardingLayout, without an active company.
      { path: 'welcome', element: <WelcomePage /> },
      { path: 'companies/new', element: <CompanyAccountOnly><RegisterCompanyPage /></CompanyAccountOnly> },
      { path: 'invitations', element: <MyInvitationsPage /> },
      { path: 'invitations/accept', element: <AcceptInvitationPage /> },
      // SaniGest owners: it does not depend on any company. Without the role it answers "Página no encontrada".
      {
        path: 'platform',
        element: <PlatformArea />,
        children: [
          { index: true, element: <Navigate to="/platform/summary" replace /> },
          { path: 'summary', element: <PlatformSummaryPage /> },
          { path: 'companies', element: <PlatformCompaniesPage /> },
          { path: 'companies/:companyId', element: <PlatformCompanyRoute /> },
          { path: 'subscriptions', element: <PlatformSubscriptionsPage /> },
          { path: 'accesses', element: <PlatformAccessesPage /> },
        ],
      },
      // Accountant of two or more companies: it does not depend on the active one either. Whoever is not one goes back to the
      // welcome page.
      { path: 'clients', element: <ClientsArea />, children: [{ index: true, element: <ClientsPage /> }] },
      // With an active company: AppLayout. (AuthLayout: only what comes before the session, in SessionGate.)
      {
        element: <RequireCompany />,
        children: [
          // Last step of the registration: with the company already active, but still outside the menu.
          { path: 'companies/plan', element: <ChoosePlanPage /> },
          {
            element: <AppLayout />,
            children: [
              { path: 'profile', element: <ProfilePage /> },
              {
                path: 'team',
                element: (
                  <RequireAnyPermission permissions={['COMPANY_READ', 'MEMBERS_READ', 'INVITATIONS_READ']}><TeamPage /></RequireAnyPermission>
                ),
                children: [
                  { index: true, element: <TeamIndexRedirect /> },
                  { path: 'company', element: <RequirePermission permission="COMPANY_READ"><CompanyTab /></RequirePermission> },
                  // Behind VITE_FEATURE_COMPANY_SETTINGS: with the flag off it answers "Página no encontrada".
                  { path: 'settings', element: <CompanySettingsRoute /> },
                  { path: 'receipts', element: <RequirePermission permission={['COMPANY_SETTINGS_READ', 'DGII_MODULES']}><FiscalSequencesTab /></RequirePermission> },
                  { path: 'subscription', element: <RequirePermission permission="SUBSCRIPTION_READ"><SubscriptionTab /></RequirePermission> },
                  { path: 'members', element: <RequirePermission permission="MEMBERS_READ"><MembersTab /></RequirePermission> },
                  { path: 'invitations', element: <RequirePermission permission="INVITATIONS_READ"><InvitationsTab /></RequirePermission> },
                ],
              },
              // Behind VITE_FEATURE_CUSTOMERS, except creation and import. `new` and `import` are fixed segments: they always win over `:customerId`.
              { path: 'customers', element: <CustomersListRoute /> },
              { path: 'customers/new', element: <RequirePermission permission="CUSTOMERS_CREATE"><NewCustomerPage /></RequirePermission> },
              { path: 'customers/import', element: <RequirePermission permission="CUSTOMERS_CREATE"><ImportCustomersPage /></RequirePermission> },
              { path: 'customers/:customerId', element: <CustomerDetailRoute /> },
              { path: 'customers/:customerId/edit', element: <EditCustomerRoute /> },
              // Behind VITE_FEATURE_SUPPLIERS: with the flag off it answers "Página no encontrada".
              { path: 'suppliers', element: <SuppliersListRoute /> },
              { path: 'suppliers/new', element: <SuppliersRoute /> },
              { path: 'suppliers/import', element: <ImportSuppliersRoute /> },
              { path: 'suppliers/:supplierId', element: <SupplierDetailRoute /> },
              { path: 'suppliers/:supplierId/edit', element: <EditSupplierRoute /> },
              // Behind VITE_FEATURE_PRODUCTS: with the flag off it answers "Página no encontrada".
              { path: 'inventory', element: <StockLevelsRoute /> },
              { path: 'inventory/lots', element: <LotsRoute /> },
              { path: 'inventory/warehouses', element: <WarehousesRoute /> },
              { path: 'inventory/warehouses/:warehouseId', element: <WarehouseRoute /> },
              { path: 'inventory/transfers', element: <TransfersRoute /> },
              { path: 'inventory/transfers/new', element: <NewTransferRoute /> },
              { path: 'inventory/transfers/:transferId', element: <TransferDetailRoute /> },
              { path: 'inventory/transfers/:transferId/edit', element: <EditTransferRoute /> },
              { path: 'products', element: <ProductsListRoute /> },
              { path: 'products/new', element: <NewProductRoute /> },
              { path: 'products/count', element: <StockCountRoute /> },
              { path: 'products/import', element: <ImportProductsRoute /> },
              { path: 'products/:productId', element: <ProductDetailRoute /> },
              { path: 'products/:productId/edit', element: <EditProductRoute /> },
              // Behind VITE_FEATURE_PURCHASES: with the flag off it answers "Página no encontrada".
              { path: 'purchases', element: <PurchasesListRoute /> },
              { path: 'purchases/new', element: <NewPurchaseRoute /> },
              { path: 'purchases/received', element: <ReceivedInvoicesRoute /> },
              { path: 'purchases/received/:receivedId', element: <ReceivedInvoiceRoute /> },
              { path: 'purchases/:purchaseId', element: <PurchaseDetailRoute /> },
              { path: 'purchases/:purchaseId/edit', element: <EditPurchaseRoute /> },
              // Behind VITE_FEATURE_DASHBOARD and REPORTS_READ: with the flag off it answers "Página no encontrada".
              { path: 'dashboard', element: <DashboardRoute /> },
              // Behind VITE_FEATURE_SALES and SALES_READ: with the flag off it answers "Página no encontrada".
              { path: 'sales', element: <SalesListRoute /> },
              { path: 'sales/:invoiceId', element: <SaleDetailRoute /> },
              // Behind VITE_FEATURE_INVOICES: with the flag off it answers "Página no encontrada".
              { path: 'pos', element: <PointOfSaleRoute /> },
              { path: 'invoices', element: <InvoicesListRoute /> },
              { path: 'invoices/new', element: <NewInvoiceRoute /> },
              { path: 'invoices/quotes', element: <QuotesListRoute /> },
              { path: 'invoices/quotes/new', element: <NewQuoteRoute /> },
              { path: 'invoices/quotes/:quoteId', element: <QuoteDetailRoute /> },
              { path: 'invoices/quotes/:quoteId/edit', element: <EditQuoteRoute /> },
              { path: 'invoices/recurring', element: <RecurringListRoute /> },
              { path: 'invoices/recurring/new', element: <NewRecurringRoute /> },
              { path: 'invoices/recurring/:recurringId', element: <RecurringDetailRoute /> },
              { path: 'invoices/recurring/:recurringId/edit', element: <EditRecurringRoute /> },
              { path: 'invoices/:invoiceId', element: <InvoiceDetailRoute /> },
              { path: 'invoices/:invoiceId/edit', element: <EditInvoiceRoute /> },
              { path: 'invoices/:invoiceId/credit-notes/:noteId', element: <CreditNoteRoute /> },
              // Behind VITE_FEATURE_RECEIVABLES: with the flag off it answers "Página no encontrada".
              { path: 'receivables', element: <ReceivablesListRoute /> },
              { path: 'receivables/by-customer', element: <ReceivablesAgingRoute /> },
              { path: 'receivables/import', element: <ImportReceivablesRoute /> },
              { path: 'receivables/:invoiceId', element: <ReceivableDetailRoute /> },
              // Behind VITE_FEATURE_PAYABLES: with the flag off it answers "Página no encontrada".
              { path: 'payables', element: <PayablesListRoute /> },
              { path: 'payables/by-supplier', element: <PayablesAgingRoute /> },
              { path: 'payables/import', element: <ImportPayablesRoute /> },
              { path: 'payables/:purchaseId', element: <PayableDetailRoute /> },
              // Behind VITE_FEATURE_MOVEMENTS and FINANCE_READ: with the flag off it answers "Página no encontrada".
              { path: 'movements', element: <MovementsRoute /> },
              { path: 'movements/reconciliation', element: <ReconciliationRoute /> },
              { path: 'movements/reconciliation/import', element: <ImportStatementRoute /> },
              // Behind VITE_FEATURE_REPORTS, REPORTS_READ and FINANCE_READ. Each report has its URL.
              { path: 'reports', element: <ReportsIndexRoute /> },
              { path: 'reports/income-statement', element: <ReportsRoute /> },
              { path: 'reports/cash-flow', element: <ReportsRoute /> },
              { path: 'reports/month-closing', element: <ReportsRoute /> },
              // Also PURCHASES_READ and EXPENSES_READ.
              { path: 'reports/606', element: <Report606Route /> },
              // Also INVOICES_READ and PAYMENTS_READ.
              { path: 'reports/607', element: <SalesFormatRoute /> },
              { path: 'reports/608', element: <SalesFormatRoute /> },
              // The permissions of the 606 and the 607.
              { path: 'reports/it1', element: <It1Route /> },
              // Behind VITE_FEATURE_CASH: with the flag off it answers "Página no encontrada".
              { path: 'cash', element: <CashRoute /> },
              { path: 'cash/sessions', element: <CashSessionsRoute /> },
              { path: 'cash/sessions/:sessionId', element: <CashSessionDetailRoute /> },
            ],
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
