import type { RequestHandler } from 'msw'
import { featureFlags } from '@/shared/config/env'

/**
 * Single MSW worker for the APIs that have no backend yet. Each mock is registered only with its flag
 * (`VITE_MOCK_*`); the rest of the requests go through untouched to the real gateway. Without flags no worker is
 * registered.
 */
export async function startMocks(): Promise<void> {
  const handlers: RequestHandler[] = []
  // The invoice mock only knows the simulated customers: with it, everything about customers is simulated (data is not mixed).
  if (featureFlags.mockCustomers || featureFlags.mockInvoices || featureFlags.mockReceivables
    || featureFlags.mockSales) handlers.push(...(await import('./customers')).createCustomersHandlers())
  // The accounts payable mock uses the simulated suppliers.
  if (featureFlags.mockSuppliers || featureFlags.mockPayables) handlers.push(...(await import('./suppliers')).createSuppliersHandlers())
  if (featureFlags.mockProducts) handlers.push(...(await import('./products')).createProductsHandlers())
  if (featureFlags.mockPurchases) handlers.push(...(await import('./purchases')).createPurchasesHandlers())
  if (featureFlags.mockInvoices) {
    handlers.push(...(await import('./invoices')).createInvoicesHandlers(), ...(await import('./quotes')).createQuotesHandlers(),
      ...(await import('./recurringInvoices')).createRecurringInvoicesHandlers())
  }
  // Only shifts: the invoices and the payments are those of accounts receivable (real or its mock).
  if (featureFlags.mockCash) handlers.push(...(await import('./cash')).createCashHandlers())
  if (featureFlags.mockReceivables) handlers.push(...(await import('./receivables')).createReceivablesHandlers())
  if (featureFlags.mockDashboard) handlers.push(...(await import('./analytics')).createAnalyticsHandlers())
  if (featureFlags.mockSales) handlers.push(...(await import('./sales')).createSalesHandlers())
  if (featureFlags.mockPayables) handlers.push(...(await import('./payables')).createPayablesHandlers())
  if (featureFlags.mockMovements) handlers.push(...(await import('./movements')).createMovementsHandlers(),
    ...(await import('./reconciliation')).createReconciliationHandlers())
  if (featureFlags.mockReports) {
    handlers.push(...(await import('./reports')).createReportsHandlers(), ...(await import('./monthClosing')).createMonthClosingHandlers(),
      ...(await import('./report606')).createReport606Handlers(),
      ...(await import('./salesTaxReports')).createSalesTaxReportHandlers(),
      ...(await import('./it1')).createIt1Handlers(), ...(await import('./taxFilings')).createTaxFilingHandlers())
  }
  if (featureFlags.mockAssistant) handlers.push(...(await import('./assistant')).createAssistantHandlers())
  if (handlers.length === 0) return
  const { setupWorker } = await import('msw/browser')
  await setupWorker(...handlers).start({ onUnhandledFrame: 'bypass', quiet: true })
}
