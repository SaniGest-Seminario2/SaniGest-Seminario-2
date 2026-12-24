import type { ReactNode } from 'react'
import { Panel } from '@/shared/ui'
import styles from './Dashboard.module.css'

/** Tarjeta del dashboard: título, subtítulo y acciones. */
export function Card({ title, subtitle, actions, children }: { title: string; subtitle?: string; actions?: ReactNode; children: ReactNode }) {
  return (
    <Panel className={styles.card}>
      <div className={styles.cardHead}>
        <div>
          <h2>{title}</h2>
          {subtitle && <p className={styles.subtitle}>{subtitle}</p>}
        </div>
        {actions}
      </div>
      {children}
    </Panel>
  )
}
