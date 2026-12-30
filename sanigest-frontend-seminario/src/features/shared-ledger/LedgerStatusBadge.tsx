import { ANNULLED_LABEL, PAYMENT_STATUS_LABELS } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'
import { Badge } from '@/shared/ui'
import type { PaymentStatus } from './model/types'

const doc = translator('documents')

const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** Payment status and, if it is late, the "Vencida" badge. */
export function LedgerStatusBadge({ paymentStatus, daysOverdue, annulled = false }: {
  paymentStatus: PaymentStatus; daysOverdue: number
  /** Fully credited invoice. */
  annulled?: boolean
}) {
  if (annulled) return <Badge tone="neutral">{ANNULLED_LABEL}</Badge>
  return (
    <>
      <Badge tone={TONES[paymentStatus]}>{PAYMENT_STATUS_LABELS[paymentStatus]}</Badge>
      {daysOverdue > 0 && <>{' '}<Badge tone="danger">{doc('paymentStatus_OVERDUE')}</Badge></>}
    </>
  )
}
