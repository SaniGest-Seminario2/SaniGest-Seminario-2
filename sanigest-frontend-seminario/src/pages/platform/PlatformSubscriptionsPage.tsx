import { useLocation, useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatDate } from '@/shared/lib/formatDate'
import { LinkButton, PageHeader, Tabs, type Column } from '@/components/ui'
import { ACTIVITY, NAME, PLAN, STATUS } from '@/components/platform/companyColumns'
import { PAYMENT_COLUMNS } from '@/components/platform/paymentColumns'
import { useGetPlatformCompaniesQuery, useGetPlatformPaymentsQuery } from '@/apis/platform/platformApi'
import { SITUATIONS, type PlatformCompany, type PlatformPayment, type SubscriptionSituation } from '@/types/platform'

const t = translator('platform')
const common = translator('common')

const PATH = '/platform/subscriptions'
const RESULTS = ['APPROVED', 'DECLINED'] as const
type PaymentResult = (typeof RESULTS)[number]

const TABS: Readonly<Record<SubscriptionSituation, { label: string; date?: string; empty: string }>> = {
  TRIAL_ENDING: { label: t('endingTrials'), date: t('trialEndsOn'), empty: t('noEndingTrials') },
  RENEWAL_FAILED: { label: t('failedRenewals'), date: t('becomesReadOnly'), empty: t('noFailedRenewals') },
  CANCELLATION: { label: t('cancellations'), date: t('paidUntil'), empty: t('noCancellations') },
  COMPLIMENTARY: { label: t('freePro'), empty: t('noFreePro') },
}

/** The charges and the subscriptions worth reviewing. The tab goes in `?view=`. */
export function PlatformSubscriptionsPage() {
  const [params] = useSearchParams()
  const view = SITUATIONS.find((text) => text === params.get('view'))
  return (
    <>
      <PageHeader title={t('subscriptions')} description={t('subscriptionsText')} />
      <Tabs label={t('subscriptions')} items={[
        { to: PATH, label: t('payments'), active: view === undefined },
        ...SITUATIONS.map((text) => ({ to: `${PATH}?view=${text}`, label: TABS[text].label, active: text === view })),
      ]}>
        {view === undefined ? <SubscriptionPayments /> : <SubscribedCompanies key={view} situation={view} />}
      </Tabs>
    </>
  )
}

const [DATE, ...REST] = PAYMENT_COLUMNS.map((column): Column<PlatformPayment> => ({ ...column, render: (companyPayment) => column.render(companyPayment.payment) }))
const COLUMNS: readonly Column<PlatformPayment>[] = [
  DATE, { key: 'company', header: t('company'), render: (companyPayment) => companyPayment.companyName }, ...REST,
]

function SubscriptionPayments() {
  const list = useListQueryParams<PaymentResult>({ statuses: RESULTS })
  const { data, error, isFetching, refetch } = useGetPlatformPaymentsQuery(
    { page: list.page, size: TABLE_PAGE_SIZE, result: list.status }, { refetchOnMountOrArgChange: true })
  return (
    <ListPanel
      caption={t('payments')}
      filter={{
        label: t('result'), value: list.status ?? '',
        options: [{ value: '', label: common('all') }, { value: 'APPROVED', label: t('approvedOnes') }, { value: 'DECLINED', label: t('declinedOnes') }],
        onChange: (value) => list.setStatus(value === '' ? undefined : (value as PaymentResult)),
      }}
      columns={COLUMNS}
      rowKey={(companyPayment) => companyPayment.payment.id}
      data={data}
      loading={isFetching}
      errorMessage={error ? getErrorMessage(error) : null}
      onRetry={() => void refetch()}
      onPageChange={list.setPage}
      emptyText={t('noPayments')}
      noResultsText={t('noPaymentsToShow')}
      filtered={list.hasFilters}
      noun={t('paymentNoun')}
      showTotal
    />
  )
}

function SubscribedCompanies({ situation }: { situation: SubscriptionSituation }) {
  const location = useLocation()
  const list = useListQueryParams({})
  const { data, error, isFetching, refetch } = useGetPlatformCompaniesQuery(
    { page: list.page, size: TABLE_PAGE_SIZE, q: list.q, situation }, { refetchOnMountOrArgChange: true })
  const { label, date, empty } = TABS[situation]
  const columns: readonly Column<PlatformCompany>[] = [
    NAME, PLAN, STATUS,
    ...(date === undefined ? [] : [{
      key: 'date', header: date, render: (platformCompany: PlatformCompany) => formatDate(situation === 'RENEWAL_FAILED' ? platformCompany.blockedAt : platformCompany.periodEnd),
    }]),
    ACTIVITY,
  ]
  return (
    <ListPanel
      caption={label}
      search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchHint'), label: common('search') }}
      filter={[]}
      columns={columns}
      rowKey={(company) => String(company.companyId)}
      actions={(company) => (
        <LinkButton to={`/platform/companies/${company.companyId}`} state={{ from: location.pathname + location.search }}>{common('viewRecord')}</LinkButton>
      )}
      data={data}
      loading={isFetching}
      errorMessage={error ? getErrorMessage(error) : null}
      onRetry={() => void refetch()}
      onPageChange={list.setPage}
      emptyText={empty}
      noResultsText={t('noneToShow')}
      filtered={list.hasFilters}
      noun={t('companyNoun')}
      showTotal
    />
  )
}
