import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/pages/pages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/shared/ui'
import { usePurchasesAccess } from '../model/purchasesAccess'

/** Like the backend: it requires `PURCHASES_READ`, reading expenses is not enough. */
export function ReceivedGuard({ children }: { children: ReactNode }) {
  const { readableTypes, isLoading } = usePurchasesAccess()
  if (!featureFlags.purchases) return <NotFoundPage />
  if (readableTypes.includes('PURCHASE')) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
