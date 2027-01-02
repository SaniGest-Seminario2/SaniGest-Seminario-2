import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'

/**
 * Supplier routes: behind VITE_FEATURE_SUPPLIERS (off, it answers "Página no encontrada") and the permission the
 * screen asks for. The backend authorizes again; this only avoids showing what would fail.
 */
export function SuppliersGuard({ need, children }: { need: 'read' | 'create' | 'update'; children: ReactNode }) {
  const { canRead, canCreate, canUpdate, isLoading } = useSuppliersAccess()
  if (!featureFlags.suppliers) return <NotFoundPage />
  if ({ read: canRead, create: canCreate, update: canUpdate }[need]) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
