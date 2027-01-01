import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { translator } from '@/shared/i18n'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/hooks/common/useListQueryParams'
import { compareQuantities, normalizeQuantity } from '@/shared/lib/quantity'
import { Button, SelectField } from '@/components/ui'
import { useGetProductsQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import type { ProductType } from '@/types/products'
import styles from '@/components/common/Picker.module.css'

const t = translator('pickers')
const common = translator('common')
const PAGE_SIZE = 20
const NO_ACCESS = t('noCatalogAccess')

/** What the list's row carries: the cost (purchases) and the sale price (invoices), without ITBIS. */
export type PickedProduct = { id: string; name: string; type: ProductType | null; cost: string | null; price: string | null }

/** Product with inventory tracking and without stock. */
const isOutOfStock = (stock: string | null) => stock !== null && compareQuantities(normalizeQuantity(stock) ?? '0', '0') <= 0

type ProductPickerProps = {
  companyId: number
  /** Types that are offered: purchases only `PRODUCT`; invoices, both. */
  types: readonly ProductType[]
  value: string
  /** `product` is `null` when the selection is cleared. */
  onChange: (id: string, product: PickedProduct | null) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Name stored in the draft, in case the item no longer comes up in the catalog. */
  currentName: string | null
  error?: string
  label?: string
  emptyLabel?: string
  /** Marks the products without stock (invoices: they cannot be issued). It does not disable them: a draft does accept them. */
  markOutOfStock?: boolean
}

/**
 * Catalog item, from the real products API: only the active ones of `types`. If they do not fit on one page it
 * offers a search on the server. The one the line already had is always an option.
 */
export function ProductPicker({ companyId, types, value, onChange, onBlur, name, ref, currentName, error,
  label = t('catalogItem'), emptyLabel = t('selectItem'), markOutOfStock = false }: ProductPickerProps) {
  const { canRead } = useProductsAccess()
  const [initial] = useState(value ? { id: value, name: currentName ?? t('currentItem') } : null)
  const [picked, setPicked] = useState<{ id: string; name: string } | null>(null)
  const [searchText, setSearchText] = useState('')
  const [q, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  // With a single type the server filters; with both, there is no need to filter.
  const type = types.length === 1 ? types[0] : undefined
  const list = useGetProductsQuery(canRead
    ? { companyId, type, status: 'ACTIVE', size: PAGE_SIZE, q: q || undefined, sort: 'name,asc' }
    : skipToken)
  const found = (list.data?.items ?? []).filter((p) => types.includes(p.type))
  const isListed = (id: string) => found.some((p) => p.id === id)
  const options = [{ value: '', label: emptyLabel }]
  if (initial && !isListed(initial.id)) options.push({ value: initial.id, label: initial.name })
  // The chosen one stays in view even if another is searched for.
  if (picked && picked.id === value && picked.id !== initial?.id && !isListed(picked.id)) options.push({ value: picked.id, label: picked.name })
  options.push(...found.map((p) => ({
    value: p.id, label: markOutOfStock && isOutOfStock(p.currentStock) ? t('outOfStock', { name: p.name }) : p.name,
  })))

  const searchable = searchText !== '' || q !== '' || (list.data?.totalPages ?? 0) > 1
  return (
    <div className={styles.picker}>
      <SelectField label={label} required options={options} name={name} ref={ref} value={value}
        hint={canRead ? undefined : NO_ACCESS} error={error} onBlur={onBlur}
        onChange={(event) => {
          const id = event.target.value
          const product = found.find((p) => p.id === id)
          const chosen = id
            ? { id, name: product?.name ?? event.target.selectedOptions[0].text, type: product?.type ?? null, cost: product?.cost ?? null, price: product?.price ?? null }
            : null
          setPicked(chosen)
          onChange(id, chosen)
        }} />
      {searchable && (
        <input type="search" aria-label={t('searchFor', { what: label.toLowerCase() })} placeholder={t('searchCatalog')} autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter would submit the form.
          onKeyDown={(event) => { if (event.key === 'Enter') event.preventDefault() }} />
      )}
      {canRead && list.isError && (
        <p className={styles.status} role="status">
          {t('catalogFailed')} <Button variant="link" onClick={() => void list.refetch()}>{common('retry')}</Button>
        </p>
      )}
    </div>
  )
}
