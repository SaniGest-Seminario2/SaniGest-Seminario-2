import type { RequestHandler } from 'msw'
import { featureFlags } from '@/shared/config/env'

/**
 * Worker único de MSW para las API que aún no tienen backend. Cada mock se registra solo con su flag
 * (`VITE_MOCK_*`); el resto de las peticiones pasa sin tocar al gateway real. Sin flags no se registra ningún worker.
 */
export async function startMocks(): Promise<void> {
  const handlers: RequestHandler[] = []
  // El mock de facturas solo conoce los clientes simulados: con él, todo clientes es simulado (no se mezclan datos).
  if (featureFlags.mockCustomers || featureFlags.mockInvoices || featureFlags.mockReceivables
    || featureFlags.mockSales) handlers.push(...(await import('./customers')).createCustomersHandlers())
  // El mock de cuentas por pagar usa los proveedores simulados.
  if (featureFlags.mockSuppliers || featureFlags.mockPayables) handlers.push(...(await import('./suppliers')).createSuppliersHandlers())
  if (featureFlags.mockProducts) handlers.push(...(await import('./products')).createProductsHandlers())
  if (featureFlags.mockPurchases) handlers.push(...(await import('./purchases')).createPurchasesHandlers())
  if (featureFlags.mockInvoices) {
    handlers.push(...(await import('./invoices')).createInvoicesHandlers(), ...(await import('./quotes')).createQuotesHandlers(),
      ...(await import('./recurringInvoices')).createRecurringInvoicesHandlers())
  }
  // Solo turnos: las facturas y los pagos son los de cuentas por cobrar (real o su mock).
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
