import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { usePurchasesAccess } from '../model/purchasesAccess'

/** Como el backend: exige `PURCHASES_READ`, no basta con leer gastos. */
export function ReceivedGuard({ children }: { children: ReactNode }) {
  const { readableTypes, isLoading } = usePurchasesAccess()
  if (!featureFlags.purchases) return <NotFoundPage />
  if (readableTypes.includes('PURCHASE')) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
