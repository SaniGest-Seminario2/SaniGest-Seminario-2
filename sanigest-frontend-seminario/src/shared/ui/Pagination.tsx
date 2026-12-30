import type { Page } from '@/shared/api'
import { Button } from './Button'
import styles from './data.module.css'
import { locale, translator } from '@/shared/i18n'

const t = translator('common')

type PaginationProps = {
  page: Pick<Page<unknown>, 'page' | 'size' | 'totalElements' | 'totalPages'>
  onPageChange: (page: number) => void
  disabled?: boolean
}

const number = new Intl.NumberFormat(locale)

/** Pagination of the backend's `Page<T>` (0-based). */
export function Pagination({ page, onPageChange, disabled = false }: PaginationProps) {
  const { page: current, size, totalElements, totalPages } = page
  const from = totalElements === 0 ? 0 : current * size + 1
  const to = Math.min((current + 1) * size, totalElements)
  const isFirst = current <= 0
  const isLast = current >= totalPages - 1
  return (
    <footer className={styles.pagination}>
      <span aria-live="polite">
        {totalElements === 0 ? t('noResults')
          : t('showingRange', { from: number.format(from), to: number.format(to), total: number.format(totalElements) })}
      </span>
      {/* With a single page the buttons add nothing. */}
      {totalPages > 1 && (
        <nav className={styles.pageButtons} aria-label={t('pagination')}>
          <Button variant="secondary" className={styles.pageButton} onClick={() => onPageChange(current - 1)} disabled={disabled || isFirst}>{t('previous')}</Button>
          <Button variant="secondary" className={styles.pageButton} onClick={() => onPageChange(current + 1)} disabled={disabled || isLast}>{t('next')}</Button>
        </nav>
      )}
    </footer>
  )
}
