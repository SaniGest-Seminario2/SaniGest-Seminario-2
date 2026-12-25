import { Badge } from '@/shared/ui'
import { ANNULLED_LABEL, PAYMENT_STATUS_LABELS, type InvoiceStatus, type PaymentStatus } from './model/types'

const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** Estado de una factura: "Borrador", "Anulada" (acreditada entera) o su estado de cobro. */
export function InvoiceStatusBadge({ status, paymentStatus, annulled }: {
  status: InvoiceStatus; paymentStatus: PaymentStatus | null; annulled: boolean
}) {
  if (status === 'DRAFT' || paymentStatus === null) return <Badge tone="neutral">Borrador</Badge>
  if (annulled) return <Badge tone="neutral">{ANNULLED_LABEL}</Badge>
  return <Badge tone={TONES[paymentStatus]}>{PAYMENT_STATUS_LABELS[paymentStatus]}</Badge>
}
