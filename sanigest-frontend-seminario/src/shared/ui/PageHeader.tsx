import type { ReactNode } from 'react'
import styles from './data.module.css'

/** Encabezado de página (`page-heading` de la maqueta). */
export function PageHeader({ title, description, actions }: { title: string; description?: string; actions?: ReactNode }) {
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
