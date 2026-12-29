import { translator, type DocumentTranslator } from '@/shared/i18n'
import { Badge } from '@/shared/ui'
import type { InvoiceStatus, PaymentStatus } from './model/types'


const onScreen = translator('documents')
const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** Estado de una factura: "Borrador", "Anulada" (acreditada entera) o su estado de cobro. */
export function InvoiceStatusBadge({ status, paymentStatus, annulled, doc = onScreen }: {
  status: InvoiceStatus; paymentStatus: PaymentStatus | null; annulled: boolean
  /** El del papel, donde también se imprime. */
  doc?: DocumentTranslator
}) {
  if (status === 'DRAFT' || paymentStatus === null) return <Badge tone="neutral">{doc('draft')}</Badge>
  if (annulled) return <Badge tone="neutral">{doc('annulled')}</Badge>
  return <Badge tone={TONES[paymentStatus]}>{doc(`paymentStatus_${paymentStatus}`)}</Badge>
}
