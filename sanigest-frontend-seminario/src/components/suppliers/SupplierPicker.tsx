import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { useGetSupplierQuery, useGetSuppliersQuery } from '@/apis/suppliers/suppliersApi'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { Button, SelectField } from '@/components/ui'
import styles from './SupplierPicker.module.css'

const t = translator('pickers')
const common = translator('common')
const PAGE_SIZE = 20
const NO_ACCESS = t('noSupplierAccess')

type SupplierPickerProps = {
  companyId: number
  value: string
  onChange: (id: string) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Name of the supplier the item already had, if the products API knows it. */
  currentName: string | null
  error?: string
  label?: string
  /** Text of the empty option. */
  emptyLabel?: string
  required?: boolean
}

/**
 * Main supplier, from the real suppliers API: it lists the active ones and, if they do not fit on one page, offers
 * a search on the server. The one the item already had is always an option, even if it is inactive, does not come
 * up in the search, the load fails or there is no permission to read suppliers.
 */
export function SupplierPicker({ companyId, value, onChange, onBlur, name, ref, currentName, error,
  label = t('mainSupplier'), emptyLabel = t('noSupplier'), required }: SupplierPickerProps) {
  const { canRead } = useSuppliersAccess()
  const [initialId] = useState(value)
  const [picked, setPicked] = useState<{ id: string; name: string } | null>(null)
  const [searchText, setSearchText] = useState('')
  const [searchQuery, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  const list = useGetSuppliersQuery(canRead ? { companyId, status: 'ACTIVE', size: PAGE_SIZE, q: searchQuery || undefined } : skipToken)
  const initial = useGetSupplierQuery(canRead && initialId ? { companyId, id: initialId } : skipToken).data

  const found = list.data?.items ?? []
  const options = [{ value: '', label: emptyLabel }]
  const isListed = (id: string) => found.some((supplier) => supplier.id === id)
  if (initialId && !isListed(initialId)) {
    const label = initial?.name ?? currentName ?? t('currentSupplier')
    options.push({ value: initialId, label: initial?.status === 'INACTIVE' ? t('inactiveSupplier', { name: label }) : label })
  }
  // The chosen one stays in view even if another is searched for.
  if (picked && picked.id === value && picked.id !== initialId && !isListed(picked.id)) {
    options.push({ value: picked.id, label: picked.name })
  }
  options.push(...found.map((supplier) => ({ value: supplier.id, label: supplier.name })))

  const searchable = searchText !== '' || searchQuery !== '' || (list.data?.totalPages ?? 0) > 1
  return (
    <div className={styles.supplier}>
      <SelectField label={label} required={required} options={options} name={name} ref={ref} value={value} disabled={!canRead}
        hint={canRead ? undefined : NO_ACCESS} error={error} onBlur={onBlur}
        onChange={(event) => {
          const id = event.target.value
          setPicked(id ? { id, name: event.target.selectedOptions[0].text } : null)
          onChange(id)
        }} />
      {searchable && (
        <input type="search" aria-label={t('searchSupplier')} placeholder={t('searchSupplierPlaceholder')} autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter would try to save the item.
          onKeyDown={(event) => { if (event.key === 'Enter') event.preventDefault() }} />
      )}
      {canRead && (
        <p className={styles.supplierStatus} role="status">
          {list.isError ? `${t('suppliersFailed')} ` : searchable && statusText(list.isFetching || searchQuery !== searchText.trim(), list.data)}
          {list.isError && <Button variant="link" onClick={() => void list.refetch()}>{common('retry')}</Button>}
        </p>
      )}
    </div>
  )
}

function statusText(searching: boolean, data: { items: unknown[]; totalElements: number } | undefined): string {
  if (searching || !data) return t('searching')
  if (data.totalElements === 0) return t('noActiveSupplier')
  return data.items.length < data.totalElements
    ? t('suppliersPartly', { shown: data.items.length, total: data.totalElements })
    : t('suppliersListed', { count: data.totalElements })
}
