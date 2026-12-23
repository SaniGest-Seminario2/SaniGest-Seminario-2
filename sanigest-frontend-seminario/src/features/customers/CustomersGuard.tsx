import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { useCustomersAccess } from './model/customersAccess'

/**
 * Listado, ficha y edición de clientes: detrás de VITE_FEATURE_CUSTOMERS (apagado responde "Página no encontrada") y
 * del permiso que pide la pantalla. La edición, además, detrás de `featureFlags.customersEdit` (el `PUT` aún no existe).
 */
export function CustomersGuard({ need, children }: { need: 'read' | 'update'; children: ReactNode }) {
  const { canRead, canUpdate, isLoading } = useCustomersAccess()
  if (!featureFlags.customers || (need === 'update' && !featureFlags.customersEdit)) return <NotFoundPage />
  if (need === 'read' ? canRead : canUpdate) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
