import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'

/**
 * Accounts receivable routes: behind VITE_FEATURE_RECEIVABLES (off, it answers "Página no encontrada") and
 * `RECEIVABLES_READ`. The backend will authorize again; this only avoids showing what would fail.
 */
export function ReceivablesGuard({ children }: { children: ReactNode }) {
  const { canRead, isLoading } = useReceivablesAccess()
  if (!featureFlags.receivables) return <NotFoundPage />
  if (canRead) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
