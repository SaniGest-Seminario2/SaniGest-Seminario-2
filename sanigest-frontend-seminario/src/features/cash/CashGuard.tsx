import type { ReactNode } from 'react'
import { Navigate } from 'react-router'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useCashAccess } from './model/cashAccess'

/**
 * Rutas de caja: detrás de VITE_FEATURE_CASH (apagado responde "Página no encontrada"). `/cash` exige operar
 * (`PAYMENTS_CREATE`); quien solo ve el historial (`CASH_SESSIONS_READ`, ACCOUNTANT) va a `/cash/sessions`.
 * `/cash/sessions` y su detalle, operar o ver el historial de todos.
 */
export function CashGuard({ need, children }: { need: 'operate' | 'see'; children: ReactNode }) {
  const access = useCashAccess()
  if (!featureFlags.cash) return <NotFoundPage />
  if (need === 'operate' ? access.canOperate : access.canSee) return <>{children}</>
  if (need === 'operate' && access.canReadAll) return <Navigate to="/cash/sessions" replace />
  return access.isLoading ? <Spinner /> : <NoAccessPage />
}
