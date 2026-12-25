import { Badge } from '@/shared/ui'
import { PAYMENT_STATUS_LABELS, type InvoiceStatus, type PaymentStatus } from './model/types'

const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** Estado de una factura: "Borrador" o su estado de cobro. */
export function InvoiceStatusBadge({ status, paymentStatus }: { status: InvoiceStatus; paymentStatus: PaymentStatus | null }) {
  if (status === 'DRAFT' || paymentStatus === null) return <Badge tone="neutral">Borrador</Badge>
  return <Badge tone={TONES[paymentStatus]}>{PAYMENT_STATUS_LABELS[paymentStatus]}</Badge>
}
