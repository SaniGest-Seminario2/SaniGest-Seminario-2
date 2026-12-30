import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetSuppliersQuery } from './api/suppliersApi'
import { useSuppliersAccess } from './model/suppliersAccess'
import { SUPPLIER_STATUSES, type SupplierListItem, type SupplierStatus } from './model/types'
import { SuppliersGuard } from './SuppliersGuard'

const t = translator('suppliers')
const common = translator('common')

export const SUPPLIERS_PAGE_SIZE = 20
const NOT_AVAILABLE = t('listUnavailable')
const EMPTY = '—'

const STATUS_OPTIONS = [
  { value: '', label: common('all') },
  { value: 'ACTIVE', label: common('status_ACTIVE') },
  { value: 'INACTIVE', label: common('status_INACTIVE') },
] as const

const COLUMNS: readonly Column<SupplierListItem>[] = [
  { key: 'name', header: t('supplier'), render: (s) => <RecordLink to={`/suppliers/${s.id}`}>{s.name}</RecordLink> },
  { key: 'contact', header: t('contact'), render: (s) => s.contactName || EMPTY },
  { key: 'phone', header: common('phone'), render: (s) => s.phone || EMPTY },
  // `null` without permission to see Cuentas por pagar.
  { key: 'balance', header: common('outstandingBalance'), align: 'end', render: (s) => (s.outstandingBalance ? formatMoney(s.outstandingBalance) : EMPTY) },
]

export function SuppliersListRoute() {
  return <SuppliersGuard need="read"><SuppliersListPage /></SuppliersGuard>
}

/** `pages/proveedores.html` of the mockup: list without indicators, with the server's search and filter. */
export function SuppliersListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, canUpdate } = useSuppliersAccess()
  const location = useLocation()
  const list = useListQueryParams<SupplierStatus>({ statuses: SUPPLIER_STATUSES })
  const { data, error, isFetching, refetch } = useGetSuppliersQuery({
    companyId, page: list.page, size: SUPPLIERS_PAGE_SIZE, q: list.q || undefined, status: list.status,
  })
  // Creation, record and edit carry it so as to return to the list with the same filters.
  const from: FromList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title={t('title')} description={t('listDescription')}
        actions={canCreate && (
          <>
            <LinkButton to="/suppliers/import" state={from}>{common('importExcel')}</LinkButton>
            <LinkButton variant="primary" to="/suppliers/new" state={from}>{t('addNew')}</LinkButton>
          </>
        )} />
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText }}
        filter={{
          value: list.status ?? '',
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as SupplierStatus)),
          options: STATUS_OPTIONS,
        }}
        columns={COLUMNS}
        rowKey={(s) => s.id}
        actions={(s) => (
          <ListRowActions>
            <LinkButton to={`/suppliers/${s.id}`} state={from}>{common('viewRecord')}</LinkButton>
            {canUpdate && <LinkButton to={`/suppliers/${s.id}/edit`} state={from}>{common('edit')}</LinkButton>}
          </ListRowActions>
        )}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={t('noSuppliers')}
        noResultsText={common('nothingFound')}
        filtered={list.hasFilters}
      />
    </>
  )
}
