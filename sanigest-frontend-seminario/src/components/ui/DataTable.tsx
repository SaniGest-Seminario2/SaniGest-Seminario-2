import { Fragment, type ReactNode } from 'react'
import { getErrorMessage } from '@/errors/apiError'
import { Alert } from './Alert'
import { Button } from './Button'
import styles from './data.module.css'
import { translator } from '@/shared/i18n'

const t = translator('common')

export type Column<T> = {
  key: string
  header: string
  render: (row: T) => ReactNode
  /** `end`: amounts and quantities, aligned to the right. */
  align?: 'end'
}

type DataTableProps<T> = {
  caption: string
  columns: readonly Column<T>[]
  rows: readonly T[] | undefined
  rowKey: (row: T) => string
  loading?: boolean
  /** Error of the query (any value; it is shown with `getErrorMessage`). */
  error?: unknown
  onRetry?: () => void
  emptyState?: ReactNode
  /** Final column of actions; if it is omitted, it is not drawn. */
  actions?: (row: T) => ReactNode
  actionsHeader?: string
  /** What does not fit in a cell, below the row and across the whole table. */
  detail?: (row: T) => ReactNode
  footer?: ReactNode
  /** Without its own card: the table lives inside a panel (as in the mockup). */
  bare?: boolean
}

const SKELETON_ROWS = 3

export function DataTable<T>({ caption, columns, rows, rowKey, loading = false, error, onRetry, emptyState, actions,
  actionsHeader = t('actions'), detail, footer, bare = false }: DataTableProps<T>) {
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
    body = Array.from({ length: SKELETON_ROWS }, (_, index) => (
      <tr key={`skeleton-${index}`} aria-hidden="true">
        {Array.from({ length: columnCount }, (__, columnIndex) => <td key={columnIndex}><span className={styles.skeleton} /></td>)}
      </tr>
    ))
  } else if (!rows || rows.length === 0) {
    return <div className={wrapper}><div className={styles.state}>{emptyState ?? <p>{t('noRecords')}</p>}</div></div>
  } else {
    body = rows.map((row) => {
      const below = detail?.(row)
      return (
        <Fragment key={rowKey(row)}>
          <tr>
            {columns.map((column) => <td key={column.key} className={column.align && styles.end}>{column.render(row)}</td>)}
            {actions && <td className={styles.actionsCell}>{actions(row)}</td>}
          </tr>
          {below && <tr><td colSpan={columnCount} className={styles.detail}>{below}</td></tr>}
        </Fragment>
      )
    })
  }

  return (
    <div className={wrapper}>
      {/* On narrow screens the table scrolls horizontally instead of breaking the design. */}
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
