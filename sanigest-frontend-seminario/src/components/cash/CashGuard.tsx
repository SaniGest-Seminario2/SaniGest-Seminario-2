import type { ReactNode } from 'react'
import { Navigate } from 'react-router'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useCashAccess } from '@/hooks/access/cashAccess'

/**
 * Cash register routes: behind VITE_FEATURE_CASH (off, it answers "Página no encontrada"). `/cash` requires
 * operating (`PAYMENTS_CREATE`); whoever only sees the history (`CASH_SESSIONS_READ`, ACCOUNTANT) goes to
 * `/cash/sessions`. `/cash/sessions` and its detail, operating or seeing everyone's history.
 */
export function CashGuard({ need, children }: { need: 'operate' | 'see'; children: ReactNode }) {
  const access = useCashAccess()
  if (!featureFlags.cash) return <NotFoundPage />
  if (need === 'operate' ? access.canOperate : access.canSee) return <>{children}</>
  if (need === 'operate' && access.canReadAll) return <Navigate to="/cash/sessions" replace />
  return access.isLoading ? <Spinner /> : <NoAccessPage />
}
