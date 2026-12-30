import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { InvoicesGuard } from '@/features/invoices/InvoicesGuard'
import { useInvoicesAccess } from '@/features/invoices/model/invoicesAccess'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetRecurringInvoicesQuery } from './api/recurringInvoicesApi'
import {
  FREQUENCY_LABELS, RECURRING_PATH, RECURRING_STATUS_LABELS, RECURRING_STATUSES, recurringPath, type RecurringStatus, type RecurringSummary,
} from './model/types'
import { RecurringStatusBadge } from './RecurringStatusBadge'
import { RECURRING_TITLE, RECURRING_DESCRIPTION, EMPTY } from './model/texts'

const t = translator('recurring')
const common = translator('common')
const doc = translator('documents')
const PAGE_SIZE = 20
const FILTERS = { status: RECURRING_STATUSES } as const
const STATUS_OPTIONS = [{ value: '', label: t('all') }, ...RECURRING_STATUSES.map((value) => ({ value, label: RECURRING_STATUS_LABELS[value] }))]

const COLUMNS: readonly Column<RecurringSummary>[] = [
  { key: 'customer', header: doc('customer'), render: (r) => <RecordLink to={recurringPath(r.id)}>{r.customerName}</RecordLink> },
  { key: 'frequency', header: t('frequency'), render: (r) => FREQUENCY_LABELS[r.frequency] },
  { key: 'nextDate', header: t('nextInvoice'), render: (r) => (r.status === 'ACTIVE' ? formatBusinessDate(r.nextDate) : '—') },
  { key: 'total', header: doc('total'), align: 'end', render: (r) => formatMoney(r.total) },
  { key: 'status', header: doc('status'), render: (r) => <RecurringStatusBadge status={r.status} /> },
]

export function RecurringListRoute() {
  return <InvoicesGuard need="read"><RecurringListPage /></InvoicesGuard>
}

function RecurringListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, createBlockedReason } = useInvoicesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, { status: RecurringStatus }>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetRecurringInvoicesQuery({
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, ...list.filters,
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
        rowKey={(r) => r.id}
        actions={(r) => <LinkButton to={recurringPath(r.id)} state={fromList}>{common('viewDetail')}</LinkButton>}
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
