import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { PLAN_LABELS, type PlanCode, type SubscriptionStatus } from '@/types/subscription'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader } from '@/components/ui'
import { ACTIVITY, NAME, PLAN, STATUS, USAGE } from '@/components/platform/companyColumns'
import { useGetPlatformCompaniesQuery } from '@/apis/platform/platformApi'
import { PLATFORM_STATUS_LABELS, PLATFORM_STATUSES } from '@/types/platform'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

const PLANS = ['BASIC', 'PRO'] as const satisfies readonly PlanCode[]
const STATUS_OPTIONS = [
  { value: '', label: t('allStatuses') }, ...PLATFORM_STATUSES.map((value) => ({ value, label: PLATFORM_STATUS_LABELS[value] })),
]
const PLAN_OPTIONS = [{ value: '', label: t('allPlans') }, ...PLANS.map((value) => ({ value, label: PLAN_LABELS[value] }))]
const COLUMNS = [NAME, PLAN, STATUS, ...USAGE, ACTIVITY]

export function PlatformCompaniesPage() {
  const location = useLocation()
  const list = useListQueryParams<SubscriptionStatus, { plan: PlanCode }>({ statuses: PLATFORM_STATUSES, filters: { plan: PLANS } })
  const { data, error, isFetching, refetch } = useGetPlatformCompaniesQuery(
    { page: list.page, size: TABLE_PAGE_SIZE, q: list.q, status: list.status, plan: list.filters.plan }, { refetchOnMountOrArgChange: true })
  const from: FromList = { from: location.pathname + location.search }
  return (
    <>
      <PageHeader title={t('companies')} description={t('companiesText')} />
      <ListPanel
        caption={t('companies')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchHint'), label: common('search') }}
        filter={[
          {
            label: doc('status'), value: list.status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setStatus(value === '' ? undefined : (value as SubscriptionStatus)),
          },
          {
            label: common('plan'), value: list.filters.plan ?? '', options: PLAN_OPTIONS,
            onChange: (value) => list.setFilter('plan', value === '' ? undefined : (value as PlanCode)),
          },
        ]}
        columns={COLUMNS}
        rowKey={(company) => String(company.companyId)}
        actions={(company) => <LinkButton to={`/platform/companies/${company.companyId}`} state={from}>{common('viewRecord')}</LinkButton>}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={t('noCompanies')}
        noResultsText={t('noneToShow')}
        filtered={list.hasFilters}
        noun={t('companyNoun')}
        showTotal
      />
    </>
  )
}
