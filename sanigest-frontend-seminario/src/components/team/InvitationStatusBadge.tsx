import { translator } from '@/shared/i18n'
import { StatusBadge } from '@/components/ui'
import type { InvitationStatus } from '@/types/team'

const t = translator('team')

const INVITATION_STATUS_LABELS: Readonly<Record<InvitationStatus, string>> = {
  PENDING: t('pending'),
  ACCEPTED: t('accepted'),
  EXPIRED: t('expired'),
  REVOKED: t('revoked'),
  DECLINED: t('declined'),
}

const VARIANTS: Readonly<Record<InvitationStatus, 'pending' | 'success' | 'neutral'>> = {
  PENDING: 'pending',
  ACCEPTED: 'success',
  EXPIRED: 'neutral',
  REVOKED: 'neutral',
  DECLINED: 'neutral',
}

export function InvitationStatusBadge({ status }: { status: InvitationStatus }) {
  return <StatusBadge variant={VARIANTS[status]}>{INVITATION_STATUS_LABELS[status]}</StatusBadge>
}
