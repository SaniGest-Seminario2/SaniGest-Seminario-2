import { translator, type DocumentTranslator } from '@/shared/i18n'
import { Badge } from '@/components/ui'
import type { InvoiceStatus } from '@/types/invoices'
import type { PaymentStatus } from '@/types/documents'


const onScreen = translator('documents')
const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** An invoice's status: "Borrador", "Anulada" (fully credited) or its collection status. */
export function InvoiceStatusBadge({ status, paymentStatus, annulled, doc = onScreen }: {
  status: InvoiceStatus; paymentStatus: PaymentStatus | null; annulled: boolean
  /** The one for paper, where it is also printed. */
  doc?: DocumentTranslator
}) {
  if (status === 'DRAFT' || paymentStatus === null) return <Badge tone="neutral">{doc('draft')}</Badge>
  if (annulled) return <Badge tone="neutral">{doc('annulled')}</Badge>
  return <Badge tone={TONES[paymentStatus]}>{doc(`paymentStatus_${paymentStatus}`)}</Badge>
}
