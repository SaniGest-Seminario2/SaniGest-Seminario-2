import type { ReactNode } from 'react'
import { getErrorMessage } from '@/shared/api'
import { Alert } from './Alert'
import { Button } from './Button'
import styles from './data.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export type Column<T> = {
  key: string
  header: string
  render: (row: T) => ReactNode
  /** `end`: importes y cantidades, alineados a la derecha. */
  align?: 'end'
}

type DataTableProps<T> = {
  caption: string
  columns: readonly Column<T>[]
  rows: readonly T[] | undefined
  rowKey: (row: T) => string
  loading?: boolean
  /** Error de la consulta (cualquier valor; se muestra con `getErrorMessage`). */
  error?: unknown
  onRetry?: () => void
  emptyState?: ReactNode
  /** Columna final de acciones; si se omite, no se dibuja. */
  actions?: (row: T) => ReactNode
  actionsHeader?: string
  footer?: ReactNode
  /** Sin tarjeta propia: la tabla vive dentro de un panel (como en la maqueta). */
  bare?: boolean
}

const SKELETON_ROWS = 3

export function DataTable<T>({ caption, columns, rows, rowKey, loading = false, error, onRetry, emptyState, actions,
  actionsHeader = t('actions'), footer, bare = false }: DataTableProps<T>) {
  const wrapper = bare ? styles.bare : styles.wrapper
  const columnCount = columns.length + (actions ? 1 : 0)
  const showSkeleton = loading && rows === undefined

  let body: ReactNode
  if (error && rows === undefined) {
    return (
      <div className={wrapper}>
        <div className={styles.state}>
          <Alert variant="error">
            <p>{getErrorMessage(error)}</p>
            {onRetry && <Button variant="link" onClick={onRetry}>{t('retry')}</Button>}
          </Alert>
        </div>
      </div>
    )
  } else if (showSkeleton) {
    body = Array.from({ length: SKELETON_ROWS }, (_, i) => (
      <tr key={`skeleton-${i}`} aria-hidden="true">
        {Array.from({ length: columnCount }, (__, j) => <td key={j}><span className={styles.skeleton} /></td>)}
      </tr>
    ))
  } else if (!rows || rows.length === 0) {
    return <div className={wrapper}><div className={styles.state}>{emptyState ?? <p>{t('noRecords')}</p>}</div></div>
  } else {
    body = rows.map((row) => (
      <tr key={rowKey(row)}>
        {columns.map((column) => <td key={column.key} className={column.align && styles.end}>{column.render(row)}</td>)}
        {actions && <td className={styles.actionsCell}>{actions(row)}</td>}
      </tr>
    ))
  }

  return (
    <div className={wrapper}>
      {/* En pantallas angostas la tabla se desplaza en horizontal en vez de romper el diseño. */}
      <div className={styles.scroll} tabIndex={0} role="region" aria-label={caption}>
        <table className={styles.table} aria-busy={loading || undefined}>
          <caption className="visually-hidden">{caption}</caption>
          <thead>
            <tr>
              {columns.map((column) => <th key={column.key} scope="col" className={column.align && styles.end}>{column.header}</th>)}
              {actions && <th scope="col" className={styles.actionsCell}>{actionsHeader}</th>}
            </tr>
          </thead>
          <tbody>{body}</tbody>
        </table>
      </div>
      {showSkeleton && <span className="visually-hidden" role="status">{t('loading')}</span>}
      {footer}
    </div>
  )
}
