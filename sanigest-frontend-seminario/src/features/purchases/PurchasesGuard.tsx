import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { usePurchasesAccess } from './model/purchasesAccess'

/**
 * Rutas de compras y gastos: detrás de VITE_FEATURE_PURCHASES (apagado responde "Página no encontrada") y del
 * permiso que pide la pantalla. El backend volverá a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function PurchasesGuard({ need, children }: { need: 'read' | 'create' | 'update'; children: ReactNode }) {
  const { canRead, canCreate, canUpdate, isLoading } = usePurchasesAccess()
  if (!featureFlags.purchases) return <NotFoundPage />
  if ({ read: canRead, create: canCreate, update: canUpdate }[need]) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
