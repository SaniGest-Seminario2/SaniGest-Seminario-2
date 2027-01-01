import type { ReactNode } from 'react'
import styles from './details.module.css'

/** The mockup's status badge: `success` = `.sg-status`, `pending` = `.sg-pending`, `neutral` = gray (final states). */
export function StatusBadge({ variant = 'success', children }: { variant?: 'success' | 'pending' | 'neutral'; children: ReactNode }) {
  return <span className={`${styles.status} ${styles[variant]}`}>{children}</span>
}
