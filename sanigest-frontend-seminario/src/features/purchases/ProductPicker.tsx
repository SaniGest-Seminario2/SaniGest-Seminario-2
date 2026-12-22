import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { useGetProductsQuery } from '@/features/products/api/productsApi'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/shared/hooks/useListQueryParams'
import { Button, SelectField } from '@/shared/ui'
import styles from './PurchaseForm.module.css'

const PAGE_SIZE = 20
const NO_ACCESS = 'No tienes permiso para consultar el catálogo.'

export type PickedProduct = { id: string; name: string; cost: string | null }

type ProductPickerProps = {
  companyId: number
  value: string
  /** `product` es `null` al quitar la selección. */
  onChange: (id: string, product: PickedProduct | null) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Nombre guardado en el borrador, por si el producto ya no sale en el catálogo. */
  currentName: string | null
  error?: string
}

/**
 * "Producto del catálogo", de la API real de productos: solo `PRODUCT` activos. Si no caben en una página ofrece una
 * búsqueda en el servidor. El que ya tenía la línea siempre es una opción.
 */
export function ProductPicker({ companyId, value, onChange, onBlur, name, ref, currentName, error }: ProductPickerProps) {
  const { canRead } = useProductsAccess()
  const [initial] = useState(value ? { id: value, name: currentName ?? 'Producto actual' } : null)
  const [picked, setPicked] = useState<{ id: string; name: string } | null>(null)
  const [searchText, setSearchText] = useState('')
  const [q, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  const list = useGetProductsQuery(canRead
    ? { companyId, type: 'PRODUCT', status: 'ACTIVE', size: PAGE_SIZE, q: q || undefined, sort: 'name,asc' }
    : skipToken)
  const found = list.data?.items ?? []
  const isListed = (id: string) => found.some((p) => p.id === id)
  const options = [{ value: '', label: 'Seleccionar artículo' }]
  if (initial && !isListed(initial.id)) options.push({ value: initial.id, label: initial.name })
  // El elegido sigue a la vista aunque se busque otro.
  if (picked && picked.id === value && picked.id !== initial?.id && !isListed(picked.id)) options.push({ value: picked.id, label: picked.name })
  options.push(...found.map((p) => ({ value: p.id, label: p.name })))

  const searchable = searchText !== '' || q !== '' || (list.data?.totalPages ?? 0) > 1
  return (
    <div className={styles.picker}>
      <SelectField label="Producto del catálogo" required options={options} name={name} ref={ref} value={value}
        hint={canRead ? undefined : NO_ACCESS} error={error} onBlur={onBlur}
        onChange={(event) => {
          const id = event.target.value
          const product = found.find((p) => p.id === id)
          const chosen = id ? { id, name: event.target.selectedOptions[0].text, cost: product?.cost ?? null } : null
          setPicked(chosen)
          onChange(id, chosen)
        }} />
      {searchable && (
        <input type="search" aria-label="Buscar producto" placeholder="Buscar producto..." autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter enviaría el formulario.
          onKeyDown={(event) => { if (event.key === 'Enter') event.preventDefault() }} />
      )}
      {canRead && list.isError && (
        <p className={styles.pickerStatus} role="status">
          No pudimos cargar el catálogo. <Button variant="link" onClick={() => void list.refetch()}>Reintentar</Button>
        </p>
      )}
    </div>
  )
}
