import { faInbox } from '@fortawesome/free-solid-svg-icons'
import type { ReactNode } from 'react'
import { Icon } from './Icon'
import styles from './ui.module.css'

export function EmptyState({ title, description, action }: { title: string; description?: string; action?: ReactNode }) {
  return (
    <div className={styles.empty}>
      <span className={styles.emptyIcon}><Icon icon={faInbox} /></span>
      <h2>{title}</h2>
      {description && <p>{description}</p>}
      {action}
    </div>
  )
}
