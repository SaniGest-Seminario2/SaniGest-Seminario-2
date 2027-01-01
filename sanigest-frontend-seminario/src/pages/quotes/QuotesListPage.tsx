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
import { useGetQuotesQuery } from '@/apis/quotes/quotesApi'
import { QUOTE_STATUS_LABELS, QUOTE_STATUSES, type QuoteStatus, type QuoteSummary } from '@/types/quotes'
import { quotePath, QUOTES_PATH } from '@/services/invoices/paths'
import { QuoteStatusBadge } from '@/components/quotes/QuoteStatusBadge'
import { QUOTES_TITLE, QUOTES_DESCRIPTION, EMPTY } from '@/constants/quotes'

const t = translator('quotes')
const common = translator('common')
const doc = translator('documents')
const FILTERS = { status: QUOTE_STATUSES } as const
const STATUS_OPTIONS = [{ value: '', label: t('all') }, ...QUOTE_STATUSES.map((value) => ({ value, label: QUOTE_STATUS_LABELS[value] }))]

const COLUMNS: readonly Column<QuoteSummary>[] = [
  { key: 'number', header: doc('number'), render: (quote) => <RecordLink to={quotePath(quote.id)}>{quote.number}</RecordLink> },
  { key: 'customer', header: doc('customer'), render: (quote) => quote.customerName },
  { key: 'issueDate', header: doc('date'), render: (quote) => formatBusinessDate(quote.issueDate) },
  { key: 'validUntil', header: doc('validUntil'), render: (quote) => formatBusinessDate(quote.validUntil) },
  { key: 'total', header: doc('total'), align: 'end', render: (quote) => formatMoney(quote.total) },
  { key: 'status', header: doc('status'), render: (quote) => <QuoteStatusBadge status={quote.status} /> },
]

export function QuotesListRoute() {
  return <InvoicesGuard need="read"><QuotesListPage /></InvoicesGuard>
}

function QuotesListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, createBlockedReason } = useInvoicesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, { status: QuoteStatus }>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetQuotesQuery({
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, ...list.filters,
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
        rowKey={(quote) => quote.id}
        actions={(quote) => <LinkButton to={quotePath(quote.id)} state={fromList}>{common('viewDetail')}</LinkButton>}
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
