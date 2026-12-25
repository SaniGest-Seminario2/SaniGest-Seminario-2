import { ANNULLED_LABEL, PAYMENT_STATUS_LABELS } from '@/features/invoices/model/types'
import { Badge } from '@/shared/ui'
import type { PaymentStatus } from './model/types'

const TONES = { PAID: 'success', PENDING: 'warning', PARTIAL: 'info' } as const satisfies Record<PaymentStatus, string>

/** Estado de pago y, si tiene atraso, la insignia "Vencida". */
export function LedgerStatusBadge({ paymentStatus, daysOverdue, annulled = false }: {
  paymentStatus: PaymentStatus; daysOverdue: number
  /** Factura acreditada entera. */
  annulled?: boolean
}) {
  if (annulled) return <Badge tone="neutral">{ANNULLED_LABEL}</Badge>
  return (
    <>
      <Badge tone={TONES[paymentStatus]}>{PAYMENT_STATUS_LABELS[paymentStatus]}</Badge>
      {daysOverdue > 0 && <>{' '}<Badge tone="danger">Vencida</Badge></>}
    </>
  )
}
