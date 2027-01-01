import { faInbox, faMagnifyingGlass } from '@fortawesome/free-solid-svg-icons'
import type { ReactNode } from 'react'
import type { Page } from '@/types/api'
import { LIST_SEARCH_MAX } from '@/hooks/common/useListQueryParams'
import { Alert, Button, DataTable, Icon, Panel, type Column } from '@/components/ui'
import styles from './ListPanel.module.css'
import { locale, translator } from '@/shared/i18n'

const t = translator('common')

export type ListFilterOption = { value: string; label: string }
export type ListFilter = { value: string; onChange: (value: string) => void; options: readonly ListFilterOption[]; label?: string }

type ListPanelProps<T> = {
  /** Accessible name of the table. */
  caption: string
  /** Without a search box if the list does not search by text. */
  search?: { value: string; onChange: (text: string) => void; placeholder?: string; label?: string }
  /** One or several dropdowns; with several, each one needs its `label`. */
  filter: ListFilter | readonly ListFilter[]
  /** `span.filter-note` of the mockup: clarification next to the filters (empty if there is nothing to say). */
  note?: ReactNode
  /** Additional controls after the dropdowns (e.g. date range). */
  extraFilters?: ReactNode
  /** Notice under the filters (e.g. an invalid date range). */
  filterError?: string | null
  /** The footer says "Mostrando N de M registros" instead of "Mostrando N registros". */
  showTotal?: boolean
  /** What the footer counts, in plural ("movimientos"); "registros" by default. */
  noun?: string
  /** Action of the footer, next to the count (e.g. "Exportar CSV"). */
  footerAction?: ReactNode
  columns: readonly Column<T>[]
  rowKey: (row: T) => string
  actions?: (row: T) => ReactNode
  /** Header of the actions column ("Acciones" by default). */
  actionsHeader?: string
  /** Current page; `undefined` while there is no data. */
  data: Page<T> | undefined
  loading: boolean
  /** Error message already resolved (or null); it is shown inside the panel with "Reintentar". */
  errorMessage: string | null
  onRetry: () => void
  onPageChange: (page: number) => void
  emptyText: string
  /** Text when there is a search or filter and nothing matches. */
  noResultsText: string
  filtered: boolean
}

const number = new Intl.NumberFormat(locale)

/**
 * The mockup's list (`.panel.table-panel`): search box and status filter, table and footer with the count. Pagination
 * and filtering belong to the server; this component only paints and reports the changes.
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
            maxLength={LIST_SEARCH_MAX} value={search.value} onChange={(event) => search.onChange(event.target.value)} />
        )}
        {filters.map((filter, index) => (
          <select key={filter.label ?? index} aria-label={filter.label ?? t('filterRecords')} value={filter.value} onChange={(event) => filter.onChange(event.target.value)}>
            {filter.options.map((choice) => <option key={choice.value} value={choice.value}>{choice.label}</option>)}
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

/** Actions of a row, 6 px apart as in the mockup. */
export function ListRowActions({ children }: { children: ReactNode }) {
  return <span className={styles.rowActions}>{children}</span>
}
