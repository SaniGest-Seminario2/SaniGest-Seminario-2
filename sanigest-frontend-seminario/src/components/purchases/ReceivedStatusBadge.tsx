import { Badge } from '@/components/ui'
import { RECEIVED_STATUS_LABELS, type ReceivedStatus } from '@/types/receivedInvoices'

const TONES = { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger' } as const satisfies Record<ReceivedStatus, string>

export function ReceivedStatusBadge({ status }: { status: ReceivedStatus }) {
  return <Badge tone={TONES[status]}>{RECEIVED_STATUS_LABELS[status]}</Badge>
}
