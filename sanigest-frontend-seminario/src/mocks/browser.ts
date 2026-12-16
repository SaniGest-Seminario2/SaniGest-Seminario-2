import { setupWorker } from 'msw/browser'
import type { RequestHandler } from 'msw'
import { featureFlags } from '@/shared/config/env'
import { createSuppliersHandlers } from './suppliers'

/**
 * Worker único de MSW para las APIs que aún no tienen backend. Cada mock se registra solo con su flag
 * (`VITE_MOCK_*`); el resto de peticiones pasa sin tocar al gateway real.
 */
export async function startMocks(): Promise<void> {
  const handlers: RequestHandler[] = []
  if (featureFlags.mockSuppliers) handlers.push(...createSuppliersHandlers())
  if (handlers.length === 0) return
  await setupWorker(...handlers).start({ onUnhandledFrame: 'bypass', quiet: true })
}
