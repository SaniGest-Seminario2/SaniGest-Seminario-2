import { skipToken } from '@reduxjs/toolkit/query'
import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetPurchasesQuery } from '@/apis/purchases/purchasesApi'
import { formatBusinessDate } from '@/services/purchases/purchaseMappers'
import { usePurchasesAccess } from '@/hooks/access/purchasesAccess'
import { PURCHASE_TYPE_LABELS, STATUS_FILTER_LABELS, STATUS_FILTERS, type PurchaseStatusFilter, type PurchaseSummary } from '@/types/purchases'
import { PURCHASE_TYPES, type PurchaseType } from '@/types/documents'
import { PurchasesGuard } from '@/components/purchases/PurchasesGuard'
import { PurchaseStatusBadge } from '@/components/purchases/PurchaseStatusBadge'
import { PURCHASES_TITLE, PURCHASES_DESCRIPTION, RANGE_ERROR } from '@/constants/purchases'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const NOT_AVAILABLE = t('listUnavailable')
const EMPTY = t('empty')

type PurchaseFilters = { type: PurchaseType; status: PurchaseStatusFilter }
const FILTERS = { type: PURCHASE_TYPES, status: STATUS_FILTERS } as const
const DATES = ['from', 'to'] as const
const typeOptions = (types: readonly PurchaseType[]) => [
  { value: '', label: t('allOperations') }, ...types.map((value) => ({ value, label: PURCHASE_TYPE_LABELS[value] })),
]
const STATUS_OPTIONS = [
  { value: '', label: t('allStatuses') }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] })),
]

/** First line and "+N" with the others. */
const conceptOf = (part: Pick<PurchaseSummary, 'concept' | 'lineCount'>) =>
  (part.lineCount > 1 ? `${part.concept} +${part.lineCount - 1}` : part.concept)

const COLUMNS: readonly Column<PurchaseSummary>[] = [
  { key: 'number', header: doc('document'), render: (purchase) => <RecordLink to={`/purchases/${purchase.id}`}>{purchase.number}</RecordLink> },
  { key: 'concept', header: doc('concept'), render: conceptOf },
  { key: 'supplier', header: doc('supplier'), render: (purchase) => purchase.supplierName },
  { key: 'date', header: doc('date'), render: (purchase) => formatBusinessDate(purchase.documentDate) },
  { key: 'type', header: common('type'), render: (purchase) => PURCHASE_TYPE_LABELS[purchase.type] },
  { key: 'total', header: doc('total'), align: 'end', render: (purchase) => formatMoney(purchase.total) },
  { key: 'balance', header: doc('balance'), align: 'end', render: (purchase) => formatMoney(purchase.balance) },
  { key: 'status', header: doc('status'), render: (purchase) => <PurchaseStatusBadge status={purchase.status} paymentStatus={purchase.paymentStatus} /> },
]

export function PurchasesListRoute() {
  return <PurchasesGuard need="read"><PurchasesListPage /></PurchasesGuard>
}

/** `#listado-compras` of the mockup (pages/compras.html): indicators of the filter and list paginated on the server. */
function PurchasesListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, canReadReceived, readableTypes } = usePurchasesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, PurchaseFilters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  // A type the user cannot read is discarded: the server would answer 403.
  const type = list.filters.type && readableTypes.includes(list.filters.type) ? list.filters.type : undefined
  const canRead = (purchaseType: PurchaseType) => readableTypes.includes(purchaseType)
  const { data, error, isFetching, refetch } = useGetPurchasesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, ...list.filters, type, from, to,
  })
  const shown = rangeError ? undefined : data
  // Creation and record carry it so as to return to the list with the same filters.
  const fromList: FromList = { from: location.pathname + location.search }
  const formatOptionalMoney = (value: string | undefined) => value && formatMoney(value)

  return (
    <>
      <PageHeader title={PURCHASES_TITLE} description={PURCHASES_DESCRIPTION}
        actions={<>
          {canReadReceived && <LinkButton to="/purchases/received">{t('receivedInvoices')}</LinkButton>}
          {canCreate && <LinkButton variant="primary" to="/purchases/new" state={fromList}>{t('newAction')}</LinkButton>}
        </>} />
      <Indicators items={[
        ...(canRead('PURCHASE') ? [{ label: t('purchases'), value: formatOptionalMoney(shown?.summary.purchases) }] : []),
        ...(canRead('EXPENSE') ? [{ label: t('operatingExpenses'), value: formatOptionalMoney(shown?.summary.expenses) }] : []),
        ...(canRead('ASSET') ? [{ label: t('assets'), value: formatOptionalMoney(shown?.summary.assets) }] : []),
        { label: doc('balanceDue'), value: formatOptionalMoney(shown?.summary.outstanding) },
        { label: t('paidOfThese'), value: formatOptionalMoney(shown?.summary.paid) },
        { label: t('operationsTotal'), value: formatOptionalMoney(shown?.summary.total) },
      ]} />
      <ListPanel
        caption={t('title')}
        search={{
          value: list.searchText, onChange: list.setSearchText, placeholder: t('searchPlaceholder'), label: common('search'),
        }}
        filter={[
          {
            label: common('type'), value: type ?? '', options: typeOptions(readableTypes),
            onChange: (value) => list.setFilter('type', value === '' ? undefined : (value as PurchaseType)),
          },
          {
            label: doc('status'), value: list.filters.status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as PurchaseStatusFilter)),
          },
        ]}
        extraFilters={(
          <>
            <label>{common('from')} <input type="date" value={from ?? ''} max={to}
              onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>{common('to')} <input type="date" value={to ?? ''} min={from}
              onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        note={featureFlags.mockPurchases && t('demoData')}
        columns={COLUMNS}
        rowKey={(purchase) => purchase.id}
        actions={(purchase) => <LinkButton to={`/purchases/${purchase.id}`} state={fromList}>{common('viewDetail')}</LinkButton>}
        data={shown}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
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
