import { Badge } from '@/shared/ui'
import { PAYMENT_STATUS_LABELS, type PaymentStatus, type PurchaseStatus } from './model/types'

const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** Estado de una operación: "Borrador" o su estado de pago. */
export function PurchaseStatusBadge({ status, paymentStatus }: { status: PurchaseStatus; paymentStatus: PaymentStatus | null }) {
  if (status === 'DRAFT' || paymentStatus === null) return <Badge tone="neutral">Borrador</Badge>
  return <Badge tone={TONES[paymentStatus]}>{PAYMENT_STATUS_LABELS[paymentStatus]}</Badge>
}
