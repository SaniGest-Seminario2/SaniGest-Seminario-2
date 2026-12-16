import { StatusBadge } from '@/shared/ui'
import type { InvitationStatus } from '../model/types'

const INVITATION_STATUS_LABELS: Readonly<Record<InvitationStatus, string>> = {
  PENDING: 'Pendiente',
  ACCEPTED: 'Aceptada',
  EXPIRED: 'Vencida',
  REVOKED: 'Revocada',
  DECLINED: 'Rechazada',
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
