import { MEMBERSHIP_STATUS_LABELS, ROLE_LABELS, type MembershipStatus, type Role } from '@/shared/types/session'
import { Badge } from '@/shared/ui'

export function RoleBadge({ role }: { role: Role }) {
  return <Badge tone={role === 'OWNER' ? 'info' : 'neutral'}>{ROLE_LABELS[role]}</Badge>
}

const STATUS_TONES = { ACTIVE: 'success', SUSPENDED: 'warning', INACTIVE: 'neutral' } as const

export function MembershipStatusBadge({ status }: { status: MembershipStatus }) {
  return <Badge tone={STATUS_TONES[status]}>{MEMBERSHIP_STATUS_LABELS[status]}</Badge>
}
