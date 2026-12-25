import { Badge } from '@/shared/ui'
import { ELECTRONIC_STATUS_LABELS, type ElectronicStatus } from './model/types'

const TONES = {
  PENDING: 'warning', IN_PROCESS: 'info', ACCEPTED: 'success', ACCEPTED_CONDITIONAL: 'warning', REJECTED: 'danger',
} as const satisfies Record<ElectronicStatus, string>

export function ElectronicStatusBadge({ status }: { status: ElectronicStatus }) {
  return <Badge tone={TONES[status]}>DGII: {ELECTRONIC_STATUS_LABELS[status]}</Badge>
}
