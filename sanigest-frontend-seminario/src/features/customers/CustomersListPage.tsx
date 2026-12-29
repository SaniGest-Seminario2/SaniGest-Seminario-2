import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetCustomerBalancesQuery } from '@/features/receivables/api/receivablesApi'
import { useReceivablesAccess } from '@/features/receivables/model/receivablesAccess'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetCustomersQuery, useGetCustomersSummaryQuery } from './api/customersApi'
import { CustomersGuard } from './CustomersGuard'
import { useCustomersAccess } from './model/customersAccess'
import { STATUSES } from './model/schemas'
import {
  CUSTOMER_SEARCH_PLACEHOLDER, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, PAYMENT_TERM_LABELS,
  type CustomerListItem, type CustomerStatus,
} from './model/types'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

export const CUSTOMERS_PAGE_SIZE = 20
const NOT_AVAILABLE = t('listUnavailable')
const EMPTY = '—'

const STATUS_OPTIONS = [
  { value: '', label: common('all') },
  { value: 'ACTIVE', label: common('status_ACTIVE') },
  { value: 'INACTIVE', label: common('status_INACTIVE') },
] as const

/** `balances` ausente: el usuario no puede ver Cuentas por cobrar y la columna no se dibuja. */
const columnsOf = (balances?: ReadonlyMap<string, string>): readonly Column<CustomerListItem>[] => [
  { key: 'name', header: t('customer'), render: (c) => <RecordLink to={`/customers/${c.id}`}>{c.fullName}</RecordLink> },
  { key: 'type', header: common('type'), render: (c) => CUSTOMER_TYPE_LABELS[c.customerType] },
  { key: 'phone', header: common('phone'), render: (c) => c.primaryPhone || EMPTY },
  { key: 'paymentTerm', header: doc('paymentCondition'), render: (c) => PAYMENT_TERM_LABELS[c.paymentTerm] },
  ...(balances ? [{
    key: 'balance', header: common('outstandingBalance'), align: 'end' as const,
    render: (c: CustomerListItem) => { const balance = balances.get(c.id); return balance ? formatMoney(balance) : EMPTY },
  }] : []),
  { key: 'status', header: doc('status'), render: (c) => <Badge tone={c.status === 'ACTIVE' ? 'success' : 'neutral'}>{CUSTOMER_STATUS_LABELS[c.status]}</Badge> },
]

export function CustomersListRoute() {
  return <CustomersGuard need="read"><CustomersListPage /></CustomersGuard>
}

/** `#listado-clientes` de la maqueta (pages/clientes.html): indicadores y listado con búsqueda y filtro del servidor. */
function CustomersListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, canUpdate, showSummary } = useCustomersAccess()
  const location = useLocation()
  const list = useListQueryParams<CustomerStatus>({ statuses: STATUSES })
  const { data, error, isFetching, refetch } = useGetCustomersQuery({
    companyId, page: list.page, size: CUSTOMERS_PAGE_SIZE, q: list.q || undefined, status: list.status,
  })
  // El saldo lo calcula billing-service con las facturas a crédito: si falla, el listado sigue y la columna queda en "—".
  const { canRead: canSeeBalances } = useReceivablesAccess()
  const customerIds = data?.items.map((c) => c.id) ?? []
  const { currentData: balances } = useGetCustomerBalancesQuery(
    { companyId, customerIds }, { skip: !canSeeBalances || customerIds.length === 0, refetchOnMountOrArgChange: true })
  const columns = columnsOf(canSeeBalances ? new Map(balances?.map((b) => [b.customerId, b.outstandingBalance])) : undefined)
  // Lo llevan el alta, la ficha y la edición para volver al listado con los mismos filtros.
  const from: FromList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title={t('title')} description={t('listDescription')}
        actions={canCreate && (
          <>
            <LinkButton to="/customers/import" state={from}>{common('importExcel')}</LinkButton>
            <LinkButton variant="primary" to="/customers/new" state={from}>{t('addNew')}</LinkButton>
          </>
        )} />
      {/* El resumen aún no existe en el backend: solo con datos simulados, para no mezclarlos con los reales. */}
      {showSummary && <Summary companyId={companyId} />}
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: CUSTOMER_SEARCH_PLACEHOLDER, label: t('searchCustomer') }}
        filter={{
          value: list.status ?? '',
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as CustomerStatus)),
          options: STATUS_OPTIONS,
          label: doc('status'),
        }}
        columns={columns}
        rowKey={(c) => c.id}
        actions={(c) => (
          <ListRowActions>
            <LinkButton to={`/customers/${c.id}`} state={from}>{common('viewRecord')}</LinkButton>
            {canUpdate && <LinkButton to={`/customers/${c.id}/edit`} state={from}>{common('edit')}</LinkButton>}
          </ListRowActions>
        )}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={t('noCustomers')}
        noResultsText={common('nothingFound')}
        filtered={list.hasFilters}
      />
    </>
  )
}

/** Indicadores de toda la empresa, sin filtros. Un fallo no impide usar el listado: quedan en "—". */
function Summary({ companyId }: { companyId: number }) {
  const { data } = useGetCustomersSummaryQuery(companyId)
  return (
    <Indicators items={[
      { label: t('totalCustomers'), value: data?.totalCustomers },
      { label: t('activeCustomers'), value: data?.activeCustomers },
      { label: t('withBalance'), value: data?.customersWithBalance },
      { label: common('outstandingBalance'), value: data?.outstandingBalance ? formatMoney(data.outstandingBalance) : null },
    ]} />
  )
}
