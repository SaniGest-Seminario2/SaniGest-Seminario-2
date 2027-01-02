import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useProductsAccess } from '@/hooks/access/productsAccess'

/**
 * Products and services routes: behind VITE_FEATURE_PRODUCTS (off, it answers "Página no encontrada") and the
 * permission the screen asks for. The backend authorizes again; this only avoids showing what would fail.
 */
export function ProductsGuard({ need, children }: { need: 'read' | 'create' | 'update' | 'adjust' | 'inventory'; children: ReactNode }) {
  const { canRead, canCreate, canUpdate, canAdjustStock, canSeeHistory, isLoading } = useProductsAccess()
  if (!featureFlags.products) return <NotFoundPage />
  if ({ read: canRead, create: canCreate, update: canUpdate, adjust: canAdjustStock, inventory: canSeeHistory }[need]) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
