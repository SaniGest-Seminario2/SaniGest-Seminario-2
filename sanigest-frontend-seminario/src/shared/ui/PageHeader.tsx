import type { ReactNode } from 'react'
import styles from './data.module.css'

type PageHeaderProps = {
  title: string
  description?: string
  actions?: ReactNode
  /**
   * Ficha, alta o edición dentro de un módulo: el título visible es el del registro y la ruta de la barra superior ya
   * dice el módulo. El `h1` queda solo para lectores de pantalla.
   */
  nested?: boolean
}

/** Encabezado de página (`page-heading` de la maqueta). */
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
