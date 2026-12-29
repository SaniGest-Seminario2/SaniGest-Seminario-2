import { faInbox, faMagnifyingGlass } from '@fortawesome/free-solid-svg-icons'
import type { ReactNode } from 'react'
import type { Page } from '@/shared/api'
import { LIST_SEARCH_MAX } from '@/shared/hooks/useListQueryParams'
import { Alert, Button, DataTable, Icon, Panel, type Column } from '@/shared/ui'
import styles from './ListPanel.module.css'
import { locale, translator } from '@/shared/i18n'

const t = translator('common')

export type ListFilterOption = { value: string; label: string }
export type ListFilter = { value: string; onChange: (value: string) => void; options: readonly ListFilterOption[]; label?: string }

type ListPanelProps<T> = {
  /** Nombre accesible de la tabla. */
  caption: string
  /** Sin buscador si el listado no busca por texto. */
  search?: { value: string; onChange: (text: string) => void; placeholder?: string; label?: string }
  /** Uno o varios desplegables; con varios, cada uno necesita su `label`. */
  filter: ListFilter | readonly ListFilter[]
  /** `span.filter-note` de la maqueta: aclaración junto a los filtros (vacío si no hay nada que decir). */
  note?: ReactNode
  /** Controles adicionales tras los desplegables (p. ej. rango de fechas). */
  extraFilters?: ReactNode
  /** Aviso bajo los filtros (p. ej. un rango de fechas inválido). */
  filterError?: string | null
  /** El pie dice "Mostrando N de M registros" en vez de "Mostrando N registros". */
  showTotal?: boolean
  /** Lo que cuenta el pie, en plural ("movimientos"); "registros" por defecto. */
  noun?: string
  /** Acción del pie, junto al conteo (p. ej. "Exportar CSV"). */
  footerAction?: ReactNode
  columns: readonly Column<T>[]
  rowKey: (row: T) => string
  actions?: (row: T) => ReactNode
  /** Encabezado de la columna de acciones ("Acciones" por defecto). */
  actionsHeader?: string
  /** Página actual; `undefined` mientras no hay datos. */
  data: Page<T> | undefined
  loading: boolean
  /** Mensaje de error ya resuelto (o null); se muestra dentro del panel con "Reintentar". */
  errorMessage: string | null
  onRetry: () => void
  onPageChange: (page: number) => void
  emptyText: string
  /** Texto cuando hay búsqueda o filtro y nada coincide. */
  noResultsText: string
  filtered: boolean
}

const number = new Intl.NumberFormat(locale)

/**
 * Listado de la maqueta (`.panel.table-panel`): buscador y filtro de estado, tabla y pie con el conteo. La paginación
 * y el filtrado son del servidor; este componente solo pinta y avisa los cambios.
 */
export function ListPanel<T>({ caption, search, filter, note, extraFilters, filterError, showTotal = false, noun = t('records'), footerAction, columns, rowKey, actions, actionsHeader, data, loading, errorMessage,
  onRetry, onPageChange, emptyText, noResultsText, filtered }: ListPanelProps<T>) {
  const rows = data?.items
  const filters = 'options' in filter ? [filter] : filter
  let content: ReactNode
  if (filterError) {
    content = null
  } else if (errorMessage && !rows) {
    content = (
      <div className={styles.state}>
        <Alert variant="error">
          <p>{errorMessage}</p>
          <Button variant="link" onClick={onRetry}>{t('retry')}</Button>
        </Alert>
      </div>
    )
  } else if (rows && rows.length === 0) {
    content = (
      <div className={styles.empty} role="status">
        <span className={styles.emptyIcon}><Icon icon={filtered ? faMagnifyingGlass : faInbox} /></span>
        {filtered ? noResultsText : emptyText}
      </div>
    )
  } else {
    content = (
      <DataTable bare caption={caption} columns={columns} rows={rows} rowKey={rowKey} loading={loading}
        actions={actions} actionsHeader={actionsHeader} />
    )
  }

  return (
    <Panel as="article" className={styles.panel}>
      <div className={styles.filters}>
        {search && (
          <input type="search" placeholder={search.placeholder ?? t('searchRecordsPlaceholder')} aria-label={search.label ?? t('searchRecords')}
            maxLength={LIST_SEARCH_MAX} value={search.value} onChange={(e) => search.onChange(e.target.value)} />
        )}
        {filters.map((f, i) => (
          <select key={f.label ?? i} aria-label={f.label ?? t('filterRecords')} value={f.value} onChange={(e) => f.onChange(e.target.value)}>
            {f.options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}
          </select>
        ))}
        {extraFilters}
        {note && <span className={styles.filterNote}>{note}</span>}
      </div>
      {filterError && <div className={styles.state}><Alert variant="error">{filterError}</Alert></div>}
      {content}
      {data && (
        <footer className={styles.footer}>
          <span aria-live="polite">
            {showTotal
              ? t('showingOf', { shown: number.format(data.items.length), total: number.format(data.totalElements), noun })
              : t('showing', { shown: number.format(data.items.length), noun })}
          </span>
          {footerAction}
          {data.totalPages > 1 && (
            <nav className={styles.pageButtons} aria-label={t('pagination')}>
              <Button variant="secondary" onClick={() => onPageChange(data.page - 1)} disabled={loading || data.page <= 0}>{t('previous')}</Button>
              <Button variant="secondary" onClick={() => onPageChange(data.page + 1)} disabled={loading || data.page >= data.totalPages - 1}>{t('next')}</Button>
            </nav>
          )}
        </footer>
      )}
    </Panel>
  )
}

/** Acciones de una fila, separadas 6 px como en la maqueta. */
export function ListRowActions({ children }: { children: ReactNode }) {
  return <span className={styles.rowActions}>{children}</span>
}
