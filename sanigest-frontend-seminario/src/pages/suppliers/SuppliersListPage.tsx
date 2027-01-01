import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetSuppliersQuery } from '@/apis/suppliers/suppliersApi'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { SUPPLIER_STATUSES, type SupplierListItem, type SupplierStatus } from '@/types/suppliers'
import { SuppliersGuard } from '@/components/suppliers/SuppliersGuard'

const t = translator('suppliers')
const common = translator('common')

const NOT_AVAILABLE = t('listUnavailable')
const EMPTY = '—'

const STATUS_OPTIONS = [
  { value: '', label: common('all') },
  { value: 'ACTIVE', label: common('status_ACTIVE') },
  { value: 'INACTIVE', label: common('status_INACTIVE') },
] as const

const COLUMNS: readonly Column<SupplierListItem>[] = [
  { key: 'name', header: t('supplier'), render: (supplier) => <RecordLink to={`/suppliers/${supplier.id}`}>{supplier.name}</RecordLink> },
  { key: 'contact', header: t('contact'), render: (supplier) => supplier.contactName || EMPTY },
  { key: 'phone', header: common('phone'), render: (supplier) => supplier.phone || EMPTY },
  // `null` without permission to see Cuentas por pagar.
  { key: 'balance', header: common('outstandingBalance'), align: 'end', render: (supplier) => (supplier.outstandingBalance ? formatMoney(supplier.outstandingBalance) : EMPTY) },
]

export function SuppliersListRoute() {
  return <SuppliersGuard need="read"><SuppliersListPage /></SuppliersGuard>
}

/** `pages/proveedores.html` of the mockup: list without indicators, with the server's search and filter. */
export function SuppliersListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, canUpdate } = useSuppliersAccess()
  const location = useLocation()
  const list = useListQueryParams<SupplierStatus>({ statuses: SUPPLIER_STATUSES })
  const { data, error, isFetching, refetch } = useGetSuppliersQuery({
    companyId, page: list.page, size: TABLE_PAGE_SIZE, q: list.q || undefined, status: list.status,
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
        rowKey={(supplier) => supplier.id}
        actions={(supplier) => (
          <ListRowActions>
            <LinkButton to={`/suppliers/${supplier.id}`} state={from}>{common('viewRecord')}</LinkButton>
            {canUpdate && <LinkButton to={`/suppliers/${supplier.id}/edit`} state={from}>{common('edit')}</LinkButton>}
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
