import { Badge } from '@/components/ui'
import { RECURRING_STATUS_LABELS, type RecurringStatus } from '@/types/recurringInvoices'

const TONES = { ACTIVE: 'success', PAUSED: 'warning', FINISHED: 'neutral' } as const satisfies Record<RecurringStatus, string>

export function RecurringStatusBadge({ status }: { status: RecurringStatus }) {
  return <Badge tone={TONES[status]}>{RECURRING_STATUS_LABELS[status]}</Badge>
}
