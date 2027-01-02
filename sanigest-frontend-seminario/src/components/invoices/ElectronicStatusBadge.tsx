import { translator } from '@/shared/i18n'
import { Badge } from '@/components/ui'
import { ELECTRONIC_STATUS_LABELS, type ElectronicStatus } from '@/types/invoices'

const t = translator('invoices')

const TONES = {
  PENDING: 'warning', IN_PROCESS: 'info', ACCEPTED: 'success', ACCEPTED_CONDITIONAL: 'warning', REJECTED: 'danger',
} as const satisfies Record<ElectronicStatus, string>

export function ElectronicStatusBadge({ status }: { status: ElectronicStatus }) {
  return <Badge tone={TONES[status]}>{t('dgiiStatus', { status: ELECTRONIC_STATUS_LABELS[status] })}</Badge>
}
