import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetCustomerBalancesQuery, useGetCustomersQuery, useGetCustomersSummaryQuery } from '@/apis/customers/customersApi'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/components/ui'
import { CustomersGuard } from '@/components/customers/CustomersGuard'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { STATUSES } from '@/schemas/customers'
import {
  CUSTOMER_SEARCH_PLACEHOLDER, CUSTOMER_STATUS_LABELS, CUSTOMER_TYPE_LABELS, PAYMENT_TERM_LABELS,
  type CustomerListItem, type CustomerStatus,
} from '@/types/customers'

const t = translator('customers')
const common = translator('common')
const doc = translator('documents')

const NOT_AVAILABLE = t('listUnavailable')
const EMPTY = '—'

const STATUS_OPTIONS = [
  { value: '', label: common('all') },
  { value: 'ACTIVE', label: common('status_ACTIVE') },
  { value: 'INACTIVE', label: common('status_INACTIVE') },
] as const

/** `balances` absent: the user cannot see Cuentas por cobrar and the column is not drawn. */
const columnsOf = (balances?: ReadonlyMap<string, string>): readonly Column<CustomerListItem>[] => [
  { key: 'name', header: t('customer'), render: (customer) => <RecordLink to={`/customers/${customer.id}`}>{customer.fullName}</RecordLink> },
  { key: 'type', header: common('type'), render: (customer) => CUSTOMER_TYPE_LABELS[customer.customerType] },
  { key: 'phone', header: common('phone'), render: (customer) => customer.primaryPhone || EMPTY },
  { key: 'paymentTerm', header: doc('paymentCondition'), render: (customer) => PAYMENT_TERM_LABELS[customer.paymentTerm] },
  ...(balances ? [{
    key: 'balance', header: common('outstandingBalance'), align: 'end' as const,
    render: (customerListItem: CustomerListItem) => { const balance = balances.get(customerListItem.id); return balance ? formatMoney(balance) : EMPTY },
  }] : []),
  { key: 'status', header: doc('status'), render: (customer) => <Badge tone={customer.status === 'ACTIVE' ? 'success' : 'neutral'}>{CUSTOMER_STATUS_LABELS[customer.status]}</Badge> },
]

export function CustomersListRoute() {
  return <CustomersGuard need="read"><CustomersListPage /></CustomersGuard>
}

/** `#listado-clientes` of the mockup (pages/clientes.html): indicators and list with the server's search and filter. */
function CustomersListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, canUpdate, showSummary } = useCustomersAccess()
  const location = useLocation()
  const list = useListQueryParams<CustomerStatus>({ statuses: STATUSES })
  const { data, error, isFetching, refetch } = useGetCustomersQuery({
    companyId, page: list.page, size: TABLE_PAGE_SIZE, q: list.q || undefined, status: list.status,
  })
  // billing-service calculates the balance with the invoices on credit: if it fails, the list goes on and the column stays at
  // "—".
  const { canRead: canSeeBalances } = useReceivablesAccess()
  const customerIds = data?.items.map((customer) => customer.id) ?? []
  const { currentData: balances } = useGetCustomerBalancesQuery(
    { companyId, customerIds }, { skip: !canSeeBalances || customerIds.length === 0, refetchOnMountOrArgChange: true })
  const columns = columnsOf(canSeeBalances ? new Map(balances?.map((balance) => [balance.customerId, balance.outstandingBalance])) : undefined)
  // Creation, record and edit carry it so as to return to the list with the same filters.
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
      {/* The summary does not exist in the backend yet: only with simulated data, so as not to mix it with the real data. */}
      {showSummary && <CustomersSummary companyId={companyId} />}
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
        rowKey={(customer) => customer.id}
        actions={(customer) => (
          <ListRowActions>
            <LinkButton to={`/customers/${customer.id}`} state={from}>{common('viewRecord')}</LinkButton>
            {canUpdate && <LinkButton to={`/customers/${customer.id}/edit`} state={from}>{common('edit')}</LinkButton>}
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

/** Indicators for the whole company, without filters. A failure does not prevent using the list: they stay at "—". */
function CustomersSummary({ companyId }: { companyId: number }) {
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
