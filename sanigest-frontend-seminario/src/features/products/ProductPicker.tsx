import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/shared/hooks/useListQueryParams'
import { compareQuantities, normalizeQuantity } from '@/shared/lib/quantity'
import { Button, SelectField } from '@/shared/ui'
import { useGetProductsQuery } from './api/productsApi'
import { useProductsAccess } from './model/productsAccess'
import type { ProductType } from './model/types'
import styles from '@/shared/components/Picker.module.css'

const PAGE_SIZE = 20
const NO_ACCESS = 'No tienes permiso para consultar el catálogo.'

/** Lo que trae la fila del listado: el costo (compras) y el precio de venta (facturas), sin ITBIS. */
export type PickedProduct = { id: string; name: string; type: ProductType | null; cost: string | null; price: string | null }

/** Sufijo de la opción de un producto con control de inventario y sin existencias. */
export const OUT_OF_STOCK_SUFFIX = ' (sin existencias)'
const isOutOfStock = (stock: string | null) => stock !== null && compareQuantities(normalizeQuantity(stock) ?? '0', '0') <= 0

type ProductPickerProps = {
  companyId: number
  /** Tipos que se ofrecen: compras solo `PRODUCT`; facturas, ambos. */
  types: readonly ProductType[]
  value: string
  /** `product` es `null` al quitar la selección. */
  onChange: (id: string, product: PickedProduct | null) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Nombre guardado en el borrador, por si el artículo ya no sale en el catálogo. */
  currentName: string | null
  error?: string
  label?: string
  emptyLabel?: string
  /** Marca los productos sin existencias (facturas: no se pueden emitir). No los deshabilita: un borrador sí los admite. */
  markOutOfStock?: boolean
}

/**
 * Artículo del catálogo, de la API real de productos: solo los activos de `types`. Si no caben en una página ofrece
 * una búsqueda en el servidor. El que ya tenía la línea siempre es una opción.
 */
export function ProductPicker({ companyId, types, value, onChange, onBlur, name, ref, currentName, error,
  label = 'Producto del catálogo', emptyLabel = 'Seleccionar artículo', markOutOfStock = false }: ProductPickerProps) {
  const { canRead } = useProductsAccess()
  const [initial] = useState(value ? { id: value, name: currentName ?? 'Artículo actual' } : null)
  const [picked, setPicked] = useState<{ id: string; name: string } | null>(null)
  const [searchText, setSearchText] = useState('')
  const [q, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  // Con un solo tipo filtra el servidor; con ambos, no hace falta filtrar.
  const type = types.length === 1 ? types[0] : undefined
  const list = useGetProductsQuery(canRead
    ? { companyId, type, status: 'ACTIVE', size: PAGE_SIZE, q: q || undefined, sort: 'name,asc' }
    : skipToken)
  const found = (list.data?.items ?? []).filter((p) => types.includes(p.type))
  const isListed = (id: string) => found.some((p) => p.id === id)
  const options = [{ value: '', label: emptyLabel }]
  if (initial && !isListed(initial.id)) options.push({ value: initial.id, label: initial.name })
  // El elegido sigue a la vista aunque se busque otro.
  if (picked && picked.id === value && picked.id !== initial?.id && !isListed(picked.id)) options.push({ value: picked.id, label: picked.name })
  options.push(...found.map((p) => ({
    value: p.id, label: markOutOfStock && isOutOfStock(p.currentStock) ? p.name + OUT_OF_STOCK_SUFFIX : p.name,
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
        <input type="search" aria-label={`Buscar ${label.toLowerCase()}`} placeholder="Buscar en el catálogo..." autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter enviaría el formulario.
          onKeyDown={(event) => { if (event.key === 'Enter') event.preventDefault() }} />
      )}
      {canRead && list.isError && (
        <p className={styles.status} role="status">
          No pudimos cargar el catálogo. <Button variant="link" onClick={() => void list.refetch()}>Reintentar</Button>
        </p>
      )}
    </div>
  )
}
