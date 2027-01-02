import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'

/**
 * Invoicing routes: behind VITE_FEATURE_INVOICES (off, it answers "Página no encontrada") and the permission the
 * screen asks for. The backend will authorize again; this only avoids showing what would fail.
 */
export function InvoicesGuard({ need, children }: { need: 'read' | 'create' | 'update'; children: ReactNode }) {
  const { canRead, canCreate, canUpdate, isLoading } = useInvoicesAccess()
  if (!featureFlags.invoices) return <NotFoundPage />
  if ({ read: canRead, create: canCreate, update: canUpdate }[need]) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
