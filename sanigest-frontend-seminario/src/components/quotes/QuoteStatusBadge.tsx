import { Badge } from '@/components/ui'
import { QUOTE_STATUS_LABELS, type QuoteStatus } from '@/types/quotes'

const TONES = { OPEN: 'info', EXPIRED: 'warning', REJECTED: 'neutral', INVOICED: 'success' } as const satisfies Record<QuoteStatus, string>

export function QuoteStatusBadge({ status }: { status: QuoteStatus }) {
  return <Badge tone={TONES[status]}>{QUOTE_STATUS_LABELS[status]}</Badge>
}
