import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useProductsAccess } from './model/productsAccess'

/**
 * Rutas de productos y servicios: detrás de VITE_FEATURE_PRODUCTS (apagado responde "Página no encontrada") y del
 * permiso que pide la pantalla. El backend vuelve a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function ProductsGuard({ need, children }: { need: 'read' | 'create' | 'update' | 'adjust'; children: ReactNode }) {
  const { canRead, canCreate, canUpdate, canAdjustStock, isLoading } = useProductsAccess()
  if (!featureFlags.products) return <NotFoundPage />
  if ({ read: canRead, create: canCreate, update: canUpdate, adjust: canAdjustStock }[need]) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
