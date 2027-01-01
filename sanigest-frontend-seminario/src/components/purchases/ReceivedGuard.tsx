import type { ReactNode } from 'react'
import { NoAccessPage, NotFoundPage } from '@/components/common/StatusPages'
import { featureFlags } from '@/shared/config/env'
import { Spinner } from '@/components/ui'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'

/** Like the backend: it requires `PURCHASES_READ` (reading expenses is not enough) and `DGII_MODULES`. */
export function ReceivedGuard({ children }: { children: ReactNode }) {
  const { canReadReceived, isLoading } = usePurchasesAccess()
  if (!featureFlags.purchases) return <NotFoundPage />
  if (canReadReceived) return <>{children}</>
  return isLoading ? <Spinner /> : <NoAccessPage />
}
