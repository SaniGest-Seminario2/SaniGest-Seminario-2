import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import type { PurchaseType } from '@/shared/types/documents'
import styles from '@/features/shared-ledger/Ledger.module.css'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Button, LinkButton } from '@/shared/ui'
import { readPermissionOf } from '@/features/access/payablesAccess'
import { MOCK_LINK_HINT, NO_PURCHASES_ACCESS } from './model/texts'

const t = translator('payables')

/**
 * Can `/purchases/:id` be opened? With the standalone mock it cannot (its `CMP-9xxxxx` purchases do not exist in
 * purchasing-service); with the real backend, if the purchases module is active and that type can be read.
 */
function usePurchaseLinkState(type: PurchaseType): 'mock' | 'denied' | 'ok' {
  const canReadType = usePermission(readPermissionOf(type))
  if (featureFlags.mockPayables) return 'mock'
  return featureFlags.purchases && canReadType ? 'ok' : 'denied'
}

/** The purchase's number, with a link to its record if it can be opened. */
export function PurchaseLink({ purchaseId, type, children, state }: { purchaseId: string; type: PurchaseType; children: string; state?: FromList }) {
  const link = usePurchaseLinkState(type)
  if (link === 'mock') return <span className={styles.disabledLink} aria-disabled="true" title={MOCK_LINK_HINT}>{children}</span>
  if (link === 'denied') return <>{children}</>
  return <Link to={`/purchases/${purchaseId}`} state={state}>{children}</Link>
}

/** "Ver compra" of the record: disabled with the mock or without the type's permission. */
export function ViewPurchaseButton({ purchaseId, type, state }: { purchaseId: string; type: PurchaseType; state?: FromList }) {
  const link = usePurchaseLinkState(type)
  if (link !== 'ok') {
    return <Button variant="link" disabled title={link === 'mock' ? MOCK_LINK_HINT : NO_PURCHASES_ACCESS}>{t('viewPurchase')}</Button>
  }
  return <LinkButton to={`/purchases/${purchaseId}`} state={state}>{t('viewPurchase')}</LinkButton>
}
