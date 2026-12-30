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
import { useGetQuotesQuery } from './api/quotesApi'
import { QUOTE_STATUS_LABELS, QUOTE_STATUSES, quotePath, QUOTES_PATH, type QuoteStatus, type QuoteSummary } from './model/types'
import { QuoteStatusBadge } from './QuoteStatusBadge'
import { QUOTES_TITLE, QUOTES_DESCRIPTION, EMPTY } from './model/texts'

const t = translator('quotes')
const common = translator('common')
const doc = translator('documents')
const PAGE_SIZE = 20
const FILTERS = { status: QUOTE_STATUSES } as const
const STATUS_OPTIONS = [{ value: '', label: t('all') }, ...QUOTE_STATUSES.map((value) => ({ value, label: QUOTE_STATUS_LABELS[value] }))]

const COLUMNS: readonly Column<QuoteSummary>[] = [
  { key: 'number', header: doc('number'), render: (q) => <RecordLink to={quotePath(q.id)}>{q.number}</RecordLink> },
  { key: 'customer', header: doc('customer'), render: (q) => q.customerName },
  { key: 'issueDate', header: doc('date'), render: (q) => formatBusinessDate(q.issueDate) },
  { key: 'validUntil', header: doc('validUntil'), render: (q) => formatBusinessDate(q.validUntil) },
  { key: 'total', header: doc('total'), align: 'end', render: (q) => formatMoney(q.total) },
  { key: 'status', header: doc('status'), render: (q) => <QuoteStatusBadge status={q.status} /> },
]

export function QuotesListRoute() {
  return <InvoicesGuard need="read"><QuotesListPage /></InvoicesGuard>
}

function QuotesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, createBlockedReason } = useInvoicesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, { status: QuoteStatus }>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetQuotesQuery({
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, ...list.filters,
  })
  const fromList: FromList = { from: location.pathname + location.search }
  return (
    <>
      <PageHeader title={QUOTES_TITLE} description={QUOTES_DESCRIPTION} actions={<>
        <LinkButton to="/invoices">{t('viewInvoices')}</LinkButton>
        {canCreate && <LinkButton variant="primary" to={`${QUOTES_PATH}/new`} state={fromList}>{t('newQuoteAction')}</LinkButton>}
        {createBlockedReason && <p role="note">{createBlockedReason}</p>}
      </>} />
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchPlaceholder'), label: common('search') }}
        filter={[{
          label: doc('status'), value: list.filters.status ?? '', options: STATUS_OPTIONS,
          onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as QuoteStatus)),
        }]}
        note={featureFlags.mockInvoices && <Badge tone="info">{common('mockBadge')}</Badge>}
        columns={COLUMNS}
        rowKey={(q) => q.id}
        actions={(q) => <LinkButton to={quotePath(q.id)} state={fromList}>{common('viewDetail')}</LinkButton>}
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
