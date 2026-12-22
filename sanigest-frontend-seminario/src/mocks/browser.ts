import type { RequestHandler } from 'msw'
import { featureFlags } from '@/shared/config/env'

/**
 * Worker único de MSW para las API que aún no tienen backend. Cada mock se registra solo con su flag
 * (`VITE_MOCK_*`); el resto de las peticiones pasa sin tocar al gateway real. Sin flags no se registra ningún worker.
 */
export async function startMocks(): Promise<void> {
  const handlers: RequestHandler[] = []
  if (featureFlags.mockCustomers) handlers.push(...(await import('./customers')).createCustomersHandlers())
  if (featureFlags.mockSuppliers) handlers.push(...(await import('./suppliers')).createSuppliersHandlers())
  if (featureFlags.mockProducts) handlers.push(...(await import('./products')).createProductsHandlers())
  if (featureFlags.mockPurchases) handlers.push(...(await import('./purchases')).createPurchasesHandlers())
  if (handlers.length === 0) return
  const { setupWorker } = await import('msw/browser')
  await setupWorker(...handlers).start({ onUnhandledFrame: 'bypass', quiet: true })
}
