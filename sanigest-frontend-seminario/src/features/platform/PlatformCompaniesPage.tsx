import { useLocation } from 'react-router'
import { PLAN_LABELS, type PlanCode, type SubscriptionStatus } from '@/features/subscription/model/types'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader } from '@/shared/ui'
import { ACTIVITY, NAME, PLAN, STATUS, USAGE } from './companyColumns'
import { useGetPlatformCompaniesQuery } from './platformApi'
import { PLATFORM_STATUS_LABELS, PLATFORM_STATUSES } from './types'

const PLANS = ['BASIC', 'PRO'] as const satisfies readonly PlanCode[]
const STATUS_OPTIONS = [
  { value: '', label: 'Todos los estados' }, ...PLATFORM_STATUSES.map((value) => ({ value, label: PLATFORM_STATUS_LABELS[value] })),
]
const PLAN_OPTIONS = [{ value: '', label: 'Todos los planes' }, ...PLANS.map((value) => ({ value, label: PLAN_LABELS[value] }))]
const COLUMNS = [NAME, PLAN, STATUS, ...USAGE, ACTIVITY]

export function PlatformCompaniesPage() {
  const location = useLocation()
  const list = useListQueryParams<SubscriptionStatus, { plan: PlanCode }>({ statuses: PLATFORM_STATUSES, filters: { plan: PLANS } })
  const { data, error, isFetching, refetch } = useGetPlatformCompaniesQuery(
    { page: list.page, size: 20, q: list.q, status: list.status, plan: list.filters.plan }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: location.pathname + location.search }
  return (
    <>
      <PageHeader title="Empresas" description="Plan, estado y consumo de cada empresa registrada." />
      <ListPanel
        caption="Empresas"
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: 'Buscar nombre, RNC o cédula', label: 'Buscar' }}
        filter={[
          {
            label: 'Estado', value: list.status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setStatus(value === '' ? undefined : (value as SubscriptionStatus)),
          },
          {
            label: 'Plan', value: list.filters.plan ?? '', options: PLAN_OPTIONS,
            onChange: (value) => list.setFilter('plan', value === '' ? undefined : (value as PlanCode)),
          },
        ]}
        columns={COLUMNS}
        rowKey={(c) => String(c.companyId)}
        actions={(c) => <LinkButton to={`/platform/companies/${c.companyId}`} state={from}>Ver ficha</LinkButton>}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText="Aún no hay empresas registradas."
        noResultsText="No hay empresas para mostrar"
        filtered={list.hasFilters}
        noun="empresas"
        showTotal
      />
    </>
  )
}
