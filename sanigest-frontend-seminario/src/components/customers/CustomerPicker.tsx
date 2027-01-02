import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect, useState, type Ref } from 'react'
import { usePermission } from '@/hooks/company/usePermission'
import styles from '@/components/common/Picker.module.css'
import { translator } from '@/shared/i18n'
import { LIST_SEARCH_DEBOUNCE_MS, LIST_SEARCH_MAX } from '@/hooks/common/useListQueryParams'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { Button, SelectField } from '@/components/ui'
import { useGetCustomersQuery } from '@/apis/customers/customersApi'
import { CUSTOMER_SEARCH_PLACEHOLDER } from '@/types/customers'

const t = translator('pickers')
const common = translator('common')
const doc = translator('documents')
const PAGE_SIZE = 20
const NO_ACCESS = t('noCustomerAccess')

/** Customers do not have credit days yet: the due date uses `defaultCreditTermDays` from the settings. */
export type PickedCustomer = { id: string; name: string; taxId: string | null }

type CustomerPickerProps = {
  companyId: number
  value: string
  /** `customer` is `null` when the selection is cleared; if the option is the draft's, `undefined` (there is no new data). */
  onChange: (id: string, customer: PickedCustomer | null | undefined) => void
  onBlur?: () => void
  name?: string
  ref?: Ref<HTMLSelectElement>
  /** Name saved in the draft, in case the customer no longer comes up in the list. */
  currentName: string | null
  error?: string
  /** In a form it is required; as a list's filter, it is not (the empty option is "Todos los clientes"). */
  required?: boolean
  emptyLabel?: string
}

/**
 * Customer of a document, from the real customer list (`GET /customers`): only the active ones, 20 per page and, if
 * they do not fit, search on the server with a debounce. It only requires `CUSTOMERS_READ`: the flag of the customer
 * screens does not apply, because here only the list is read. The search is accent-sensitive (a limitation of
 * customer-service).
 */
export function CustomerPicker({ companyId, value, onChange, onBlur, name, ref, currentName, error, required = true,
  emptyLabel = t('selectCustomer') }: CustomerPickerProps) {
  const canRead = usePermission('CUSTOMERS_READ')
  const [initial] = useState(value ? { id: value, name: currentName ?? t('currentCustomer') } : null)
  const [picked, setPicked] = useState<PickedCustomer | null>(null)
  const [searchText, setSearchText] = useState('')
  const [searchQuery, setQ] = useState('')
  useEffect(() => {
    const id = setTimeout(() => setQ(searchText.trim()), LIST_SEARCH_DEBOUNCE_MS)
    return () => clearTimeout(id)
  }, [searchText])

  const list = useGetCustomersQuery(canRead
    ? { companyId, status: 'ACTIVE', size: PAGE_SIZE, q: searchQuery || undefined, sort: 'name,asc' }
    : skipToken)
  const found = list.data?.items ?? []
  const isListed = (id: string) => found.some((customer) => customer.id === id)
  const options = [{ value: '', label: emptyLabel }]
  if (initial && !isListed(initial.id)) options.push({ value: initial.id, label: initial.name })
  // The chosen one stays in view even if another is searched for.
  if (picked && picked.id === value && picked.id !== initial?.id && !isListed(picked.id)) options.push({ value: picked.id, label: picked.name })
  options.push(...found.map((customer) => ({ value: customer.id, label: customer.taxId ? `${customer.fullName} · ${formatTaxId(customer.taxId)}` : customer.fullName })))

  const searchable = searchText !== '' || searchQuery !== '' || (list.data?.totalPages ?? 0) > 1
  return (
    <div className={styles.picker}>
      <SelectField label={doc('customer')} required={required} options={options} name={name} ref={ref} value={value} disabled={!canRead}
        hint={canRead ? undefined : NO_ACCESS} error={error} onBlur={onBlur}
        onChange={(event) => {
          const id = event.target.value
          const row = found.find((customer) => customer.id === id)
          const chosen = row
            ? { id, name: row.fullName, taxId: row.taxId }
            : picked?.id === id ? picked : null
          setPicked(chosen)
          onChange(id, id === '' ? null : chosen ?? undefined)
        }} />
      {searchable && (
        <input type="search" aria-label={t('searchCustomer')} placeholder={CUSTOMER_SEARCH_PLACEHOLDER} autoComplete="off"
          maxLength={LIST_SEARCH_MAX} value={searchText} onChange={(event) => setSearchText(event.target.value)}
          // Enter would submit the form.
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
