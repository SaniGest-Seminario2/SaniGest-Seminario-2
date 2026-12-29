import { Link } from 'react-router'
import { usePermission } from '@/features/company/usePermission'
import type { PurchaseType } from '@/features/purchases/model/types'
import styles from '@/features/shared-ledger/Ledger.module.css'
import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Button, LinkButton } from '@/shared/ui'
import { readPermissionOf } from './model/payablesAccess'
import { MOCK_LINK_HINT, NO_PURCHASES_ACCESS } from './model/texts'

const t = translator('payables')

/**
 * ¿Se puede abrir `/purchases/:id`? Con el mock autónomo no (sus compras `CMP-9xxxxx` no existen en purchasing-service);
 * con el backend real, si el módulo de compras está activo y se puede leer ese tipo.
 */
function usePurchaseLinkState(type: PurchaseType): 'mock' | 'denied' | 'ok' {
  const canReadType = usePermission(readPermissionOf(type))
  if (featureFlags.mockPayables) return 'mock'
  return featureFlags.purchases && canReadType ? 'ok' : 'denied'
}

/** El número de la compra, con enlace a su ficha si se puede abrir. */
export function PurchaseLink({ purchaseId, type, children, state }: { purchaseId: string; type: PurchaseType; children: string; state?: FromList }) {
  const link = usePurchaseLinkState(type)
  if (link === 'mock') return <span className={styles.disabledLink} aria-disabled="true" title={MOCK_LINK_HINT}>{children}</span>
  if (link === 'denied') return <>{children}</>
  return <Link to={`/purchases/${purchaseId}`} state={state}>{children}</Link>
}

/** "Ver compra" de la ficha: deshabilitado con el mock o sin permiso del tipo. */
export function ViewPurchaseButton({ purchaseId, type, state }: { purchaseId: string; type: PurchaseType; state?: FromList }) {
  const link = usePurchaseLinkState(type)
  if (link !== 'ok') {
    return <Button variant="link" disabled title={link === 'mock' ? MOCK_LINK_HINT : NO_PURCHASES_ACCESS}>{t('viewPurchase')}</Button>
  }
  return <LinkButton to={`/purchases/${purchaseId}`} state={state}>{t('viewPurchase')}</LinkButton>
}
