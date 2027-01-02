import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetRecurringInvoicesQuery } from '@/apis/recurring-invoices/recurringInvoicesApi'
import { FREQUENCY_LABELS, RECURRING_STATUS_LABELS, RECURRING_STATUSES, type RecurringStatus, type RecurringSummary } from '@/types/recurringInvoices'
import { RECURRING_PATH, recurringPath } from '@/services/invoices/paths'
import { RecurringStatusBadge } from '@/components/recurring-invoices/RecurringStatusBadge'
import { RECURRING_TITLE, RECURRING_DESCRIPTION, EMPTY } from '@/constants/recurringInvoices'

const t = translator('recurring')
const common = translator('common')
const doc = translator('documents')
const FILTERS = { status: RECURRING_STATUSES } as const
const STATUS_OPTIONS = [{ value: '', label: t('all') }, ...RECURRING_STATUSES.map((value) => ({ value, label: RECURRING_STATUS_LABELS[value] }))]

const COLUMNS: readonly Column<RecurringSummary>[] = [
  { key: 'customer', header: doc('customer'), render: (recurringInvoice) => <RecordLink to={recurringPath(recurringInvoice.id)}>{recurringInvoice.customerName}</RecordLink> },
  { key: 'frequency', header: t('frequency'), render: (recurringInvoice) => FREQUENCY_LABELS[recurringInvoice.frequency] },
  { key: 'nextDate', header: t('nextInvoice'), render: (recurringInvoice) => (recurringInvoice.status === 'ACTIVE' ? formatBusinessDate(recurringInvoice.nextDate) : '—') },
  { key: 'total', header: doc('total'), align: 'end', render: (recurringInvoice) => formatMoney(recurringInvoice.total) },
  { key: 'status', header: doc('status'), render: (recurringInvoice) => <RecurringStatusBadge status={recurringInvoice.status} /> },
]

export function RecurringListRoute() {
  return <InvoicesGuard need="read"><RecurringListPage /></InvoicesGuard>
}

function RecurringListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, createBlockedReason } = useInvoicesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, { status: RecurringStatus }>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetRecurringInvoicesQuery({
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, ...list.filters,
  })
  const fromList: FromList = { from: location.pathname + location.search }
  return (
    <>
      <PageHeader title={RECURRING_TITLE} description={RECURRING_DESCRIPTION} actions={<>
        <LinkButton to="/invoices">{t('viewInvoices')}</LinkButton>
        {canCreate && <LinkButton variant="primary" to={`${RECURRING_PATH}/new`} state={fromList}>{t('newAction')}</LinkButton>}
        {createBlockedReason && <p role="note">{createBlockedReason}</p>}
      </>} />
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchPlaceholder'), label: common('search') }}
        filter={[{
          label: doc('status'), value: list.filters.status ?? '', options: STATUS_OPTIONS,
          onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as RecurringStatus)),
        }]}
        note={featureFlags.mockInvoices && <Badge tone="info">{common('mockBadge')}</Badge>}
        columns={COLUMNS}
        rowKey={(recurringInvoice) => recurringInvoice.id}
        actions={(recurringInvoice) => <LinkButton to={recurringPath(recurringInvoice.id)} state={fromList}>{common('viewDetail')}</LinkButton>}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={EMPTY}
        noResultsText={EMPTY}
        filtered={list.hasFilters}
        showTotal
      />
    </>
  )
}
