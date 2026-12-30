import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { usePayablesAccess } from './model/payablesAccess'

/**
 * Accounts payable routes: behind VITE_FEATURE_PAYABLES (off, it answers "Página no encontrada") and
 * `PAYABLES_READ`. The backend will authorize again; this only avoids showing what would fail.
 */
export function PayablesGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = usePayablesAccess()
  if (!featureFlags.payables) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
