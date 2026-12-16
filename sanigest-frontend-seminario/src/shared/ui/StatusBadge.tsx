import type { ReactNode } from 'react'
import styles from './details.module.css'

/** Insignia de estado de la maqueta: `success` = `.sg-status`, `pending` = `.sg-pending`, `neutral` = gris (estados finales). */
export function StatusBadge({ variant = 'success', children }: { variant?: 'success' | 'pending' | 'neutral'; children: ReactNode }) {
  return <span className={`${styles.status} ${styles[variant]}`}>{children}</span>
}
