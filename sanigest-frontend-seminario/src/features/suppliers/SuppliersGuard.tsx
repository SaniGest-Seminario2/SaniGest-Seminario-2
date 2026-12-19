import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useSuppliersAccess } from './model/suppliersAccess'

/**
 * Rutas de proveedores: detrás de VITE_FEATURE_SUPPLIERS (apagado responde "Página no encontrada") y del permiso
 * que pide la pantalla. El backend vuelve a autorizar; esto solo evita mostrar lo que fallaría.
 */
export function SuppliersGuard({ need, children }: { need: 'read' | 'create' | 'update'; children: ReactNode }) {
  const { canRead, canCreate, canUpdate, isLoading } = useSuppliersAccess()
  if (!featureFlags.suppliers) return <NotFoundPage />
  if ({ read: canRead, create: canCreate, update: canUpdate }[need]) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
