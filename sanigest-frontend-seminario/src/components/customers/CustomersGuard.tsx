import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { useCustomersAccess } from '@/hooks/access/customersAccess'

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
