import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { usePermission } from '@/features/company/usePermission'
import styles from '@/shared/components/Picker.module.css'
import { translator } from '@/shared/i18n'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/shared/hooks/useListQueryParams'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { Button, SelectField } from '@/shared/ui'
import { useGetCustomersQuery } from './api/customersApi'
import { CUSTOMER_SEARCH_PLACEHOLDER } from './model/types'

const t = translator('pickers')
const common = translator('common')
const doc = translator('documents')
const PAGE_SIZE = 20
const NO_ACCESS = t('noCustomerAccess')

/** Los clientes aún no tienen plazo de crédito: el vencimiento usa `defaultCreditTermDays` de la configuración. */
export type PickedCustomer = { id: string; name: string; taxId: string | null }

type CustomerPickerProps = {
  companyId: number
  value: string
  /** `customer` es `null` al quitar la selección; si la opción es la del borrador, `undefined` (no hay datos nuevos). */
  onChange: (id: string, customer: PickedCustomer | null | undefined) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Nombre guardado en el borrador, por si el cliente ya no sale en el listado. */
  currentName: string | null
  error?: string
  /** En un formulario es obligatorio; como filtro de un listado, no (la opción vacía es "Todos los clientes"). */
  required?: boolean
  emptyLabel?: string
}

/**
 * Cliente de un documento, del listado real de clientes (`GET /customers`): solo los activos, 20 por página y, si no
 * caben, búsqueda en el servidor con debounce. Solo exige `CUSTOMERS_READ`: el flag de las pantallas de clientes no
 * aplica, porque aquí solo se lee el listado. La búsqueda distingue acentos (limitación de customer-service).
 */
export function CustomerPicker({ companyId, value, onChange, onBlur, name, ref, currentName, error, required = true,
  emptyLabel = t('selectCustomer') }: CustomerPickerProps) {
  const canRead = usePermission('CUSTOMERS_READ')
  const [initial] = useState(value ? { id: value, name: currentName ?? t('currentCustomer') } : null)
  const [picked, setPicked] = useState<PickedCustomer | null>(null)
  const [searchText, setSearchText] = useState('')
  const [q, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  const list = useGetCustomersQuery(canRead
    ? { companyId, status: 'ACTIVE', size: PAGE_SIZE, q: q || undefined, sort: 'name,asc' }
    : skipToken)
  const found = list.data?.items ?? []
  const isListed = (id: string) => found.some((c) => c.id === id)
  const options = [{ value: '', label: emptyLabel }]
  if (initial && !isListed(initial.id)) options.push({ value: initial.id, label: initial.name })
  // El elegido sigue a la vista aunque se busque otro.
  if (picked && picked.id === value && picked.id !== initial?.id && !isListed(picked.id)) options.push({ value: picked.id, label: picked.name })
  options.push(...found.map((c) => ({ value: c.id, label: c.taxId ? `${c.fullName} · ${formatTaxId(c.taxId)}` : c.fullName })))

  const searchable = searchText !== '' || q !== '' || (list.data?.totalPages ?? 0) > 1
  return (
    <div className={styles.picker}>
      <SelectField label={doc('customer')} required={required} options={options} name={name} ref={ref} value={value} disabled={!canRead}
        hint={canRead ? undefined : NO_ACCESS} error={error} onBlur={onBlur}
        onChange={(event) => {
          const id = event.target.value
          const row = found.find((c) => c.id === id)
          const chosen = row
            ? { id, name: row.fullName, taxId: row.taxId }
            : picked?.id === id ? picked : null
          setPicked(chosen)
          onChange(id, id === '' ? null : chosen ?? undefined)
        }} />
      {searchable && (
        <input type="search" aria-label={t('searchCustomer')} placeholder={CUSTOMER_SEARCH_PLACEHOLDER} autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter enviaría el formulario.
          onKeyDown={(event) => { if (event.key === 'Enter') event.preventDefault() }} />
      )}
      {canRead && list.isError && (
        <p className={styles.status} role="status">
          {t('customersFailed')} <Button variant="link" onClick={() => void list.refetch()}>{common('retry')}</Button>
        </p>
      )}
    </div>
  )
}
