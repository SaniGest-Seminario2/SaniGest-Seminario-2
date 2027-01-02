import type { SubscriptionStatus } from '@/types/subscription'
import { Badge } from '@/components/ui'
import styles from './platform.module.css'
import { PLATFORM_STATUS_LABELS } from '@/types/platform'

const TONES = {
  ACTIVE: 'success', TRIAL: 'info', PAST_DUE: 'warning', READ_ONLY: 'danger', CANCELED: 'neutral', SUSPENDED: 'danger',
} as const satisfies Record<SubscriptionStatus, string>

export function PlatformStatusBadge({ status }: { status: SubscriptionStatus }) {
  return <span className={styles.status}><Badge tone={TONES[status]}>{PLATFORM_STATUS_LABELS[status]}</Badge></span>
}
