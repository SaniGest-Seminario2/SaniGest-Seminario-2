import type { ReactNode } from 'react'
import styles from './data.module.css'

type PageHeaderProps = {
  title: string
  description?: string
  actions?: ReactNode
  /**
   * Record, creation or edit inside a module: the visible title is the record's and the top bar's path already says
   * the module. The `h1` is left only for screen readers.
   */
  nested?: boolean
}

/** Page header (`page-heading` of the mockup). */
export function PageHeader({ title, description, actions, nested = false }: PageHeaderProps) {
  if (nested) return <h1 className="visually-hidden">{title}</h1>
  return (
    <header className={styles.pageHeading}>
      <div>
        <h1>{title}</h1>
        {description && <p>{description}</p>}
      </div>
      {actions && <div className={styles.headingActions}>{actions}</div>}
    </header>
  )
}
