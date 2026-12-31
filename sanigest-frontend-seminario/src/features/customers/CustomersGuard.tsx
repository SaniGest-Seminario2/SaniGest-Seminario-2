import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/shared/components/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useCustomersAccess } from '@/features/access/customersAccess'

/**
 * List, record and edit of customers: behind VITE_FEATURE_CUSTOMERS (off, it answers "Página no encontrada") and the
 * permission the screen asks for.
 */
export function CustomersGuard({ need, children }: { need: 'read' | 'update'; children: ReactNode }) {
  const { canRead, canUpdate, isLoading } = useCustomersAccess()
  if (!featureFlags.customers) return <NotFoundPage />
  if (need === 'read' ? canRead : canUpdate) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
