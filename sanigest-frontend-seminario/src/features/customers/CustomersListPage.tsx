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

export const CUSTOMERS_PAGE_SIZE = 20
const NOT_AVAILABLE = 'El listado de clientes no está disponible en este momento.'
const EMPTY = '—'

const STATUS_OPTIONS = [
  { value: '', label: 'Todos' },
  { value: 'ACTIVE', label: 'Activo' },
  { value: 'INACTIVE', label: 'Inactivo' },
] as const

/** `balances` ausente: el usuario no puede ver Cuentas por cobrar y la columna no se dibuja. */
const columnsOf = (balances?: ReadonlyMap<string, string>): readonly Column<CustomerListItem>[] => [
  { key: 'name', header: 'Cliente', render: (c) => <RecordLink to={`/customers/${c.id}`}>{c.fullName}</RecordLink> },
  { key: 'type', header: 'Tipo', render: (c) => CUSTOMER_TYPE_LABELS[c.customerType] },
  { key: 'phone', header: 'Teléfono', render: (c) => c.primaryPhone || EMPTY },
  { key: 'paymentTerm', header: 'Condición de pago', render: (c) => PAYMENT_TERM_LABELS[c.paymentTerm] },
  ...(balances ? [{
    key: 'balance', header: 'Balance pendiente', align: 'end' as const,
    render: (c: CustomerListItem) => { const balance = balances.get(c.id); return balance ? formatMoney(balance) : EMPTY },
  }] : []),
  { key: 'status', header: 'Estado', render: (c) => <Badge tone={c.status === 'ACTIVE' ? 'success' : 'neutral'}>{CUSTOMER_STATUS_LABELS[c.status]}</Badge> },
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
      <PageHeader title="Clientes" description="Consulta y administra los clientes de tu empresa."
        actions={canCreate && (
          <>
            <LinkButton to="/customers/import" state={from}>Importar desde Excel</LinkButton>
            <LinkButton variant="primary" to="/customers/new" state={from}>+ Nuevo cliente</LinkButton>
          </>
        )} />
      {/* El resumen aún no existe en el backend: solo con datos simulados, para no mezclarlos con los reales. */}
      {showSummary && <Summary companyId={companyId} />}
      <ListPanel
        caption="Clientes"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: CUSTOMER_SEARCH_PLACEHOLDER, label: 'Buscar cliente' }}
        filter={{
          value: list.status ?? '',
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as CustomerStatus)),
          options: STATUS_OPTIONS,
          label: 'Estado',
        }}
        columns={columns}
        rowKey={(c) => c.id}
        actions={(c) => (
          <ListRowActions>
            <LinkButton to={`/customers/${c.id}`} state={from}>Ver ficha</LinkButton>
            {canUpdate && <LinkButton to={`/customers/${c.id}/edit`} state={from}>Editar</LinkButton>}
          </ListRowActions>
        )}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText="Todavía no hay clientes registrados."
        noResultsText="No hay resultados."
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
      { label: 'Total de clientes', value: data?.totalCustomers },
      { label: 'Clientes activos', value: data?.activeCustomers },
      { label: 'Con saldo pendiente', value: data?.customersWithBalance },
      { label: 'Balance pendiente', value: data?.outstandingBalance ? formatMoney(data.outstandingBalance) : null },
    ]} />
  )
}
