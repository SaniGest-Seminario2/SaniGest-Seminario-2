import { translator, type Translator } from '@/shared/i18n'
import { Badge } from '@/components/ui'
import type { PaymentStatus, PurchaseStatus } from '@/types/purchases'

const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** An operation's status: "Borrador" or its payment status. */
export function PurchaseStatusBadge({ status, paymentStatus, t = translator('purchases') }: {
  status: PurchaseStatus
  paymentStatus: PaymentStatus | null
  t?: Translator<'purchases'>
}) {
  if (status === 'DRAFT' || paymentStatus === null) return <Badge tone="neutral">{t('status_DRAFT')}</Badge>
  return <Badge tone={TONES[paymentStatus]}>{t(`status_${paymentStatus}`)}</Badge>
}
