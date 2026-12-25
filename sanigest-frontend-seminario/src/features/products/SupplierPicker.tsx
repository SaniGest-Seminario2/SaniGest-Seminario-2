import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { useGetSupplierQuery, useGetSuppliersQuery } from '@/features/suppliers/api/suppliersApi'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/shared/hooks/useListQueryParams'
import { Button, SelectField } from '@/shared/ui'
import styles from './ProductForm.module.css'

const PAGE_SIZE = 20
const NO_ACCESS = 'No tienes permiso para consultar los proveedores.'

type SupplierPickerProps = {
  companyId: number
  value: string
  onChange: (id: string) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Nombre del proveedor que ya tenía el artículo, si la API de productos lo conoce. */
  currentName: string | null
  error?: string
  label?: string
  /** Texto de la opción vacía. */
  emptyLabel?: string
  required?: boolean
}

/**
 * Proveedor principal, de la API real de proveedores: lista los activos y, si no caben en una página, ofrece una
 * búsqueda en el servidor. El que ya tenía el artículo siempre es una opción, aunque esté inactivo, no salga en la
 * búsqueda, falle la carga o no haya permiso para leer proveedores.
 */
export function SupplierPicker({ companyId, value, onChange, onBlur, name, ref, currentName, error,
  label = 'Proveedor principal', emptyLabel = 'Sin proveedor asignado', required }: SupplierPickerProps) {
  const { canRead } = useSuppliersAccess()
  const [initialId] = useState(value)
  const [picked, setPicked] = useState<{ id: string; name: string } | null>(null)
  const [searchText, setSearchText] = useState('')
  const [q, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  const list = useGetSuppliersQuery(canRead ? { companyId, status: 'ACTIVE', size: PAGE_SIZE, q: q || undefined } : skipToken)
  const initial = useGetSupplierQuery(canRead && initialId ? { companyId, id: initialId } : skipToken).data

  const found = list.data?.items ?? []
  const options = [{ value: '', label: emptyLabel }]
  const isListed = (id: string) => found.some((s) => s.id === id)
  if (initialId && !isListed(initialId)) {
    const label = initial?.name ?? currentName ?? 'Proveedor actual'
    options.push({ value: initialId, label: initial?.status === 'INACTIVE' ? `${label} (inactivo)` : label })
  }
  // El elegido sigue a la vista aunque se busque otro.
  if (picked && picked.id === value && picked.id !== initialId && !isListed(picked.id)) {
    options.push({ value: picked.id, label: picked.name })
  }
  options.push(...found.map((s) => ({ value: s.id, label: s.name })))

  const searchable = searchText !== '' || q !== '' || (list.data?.totalPages ?? 0) > 1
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
        <input type="search" aria-label="Buscar proveedor" placeholder="Buscar proveedor..." autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter buscaría guardar el artículo.
          onKeyDown={(event) => { if (event.key === 'Enter') event.preventDefault() }} />
      )}
      {canRead && (
        <p className={styles.supplierStatus} role="status">
          {list.isError ? 'No pudimos cargar los proveedores. ' : searchable && statusText(list.isFetching || q !== searchText.trim(), list.data)}
          {list.isError && <Button variant="link" onClick={() => void list.refetch()}>Reintentar</Button>}
        </p>
      )}
    </div>
  )
}

function statusText(searching: boolean, data: { items: unknown[]; totalElements: number } | undefined): string {
  if (searching || !data) return 'Buscando…'
  if (data.totalElements === 0) return 'Ningún proveedor activo coincide con la búsqueda.'
  return data.items.length < data.totalElements
    ? `En la lista: ${data.items.length} de ${data.totalElements} proveedores activos. Busca por nombre para ver otros.`
    : `En la lista: ${data.totalElements} ${data.totalElements === 1 ? 'proveedor activo' : 'proveedores activos'}.`
}
