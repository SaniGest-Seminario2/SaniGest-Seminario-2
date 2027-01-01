import { skipToken } from '@reduxjs/toolkit/query'
import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { QUOTES_PATH, RECURRING_PATH } from '@/services/invoices/paths'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetInvoicesQuery } from '@/apis/invoices/invoicesApi'
import { ElectronicStatusBadge } from '@/components/invoices/ElectronicStatusBadge'
import { InvoicesGuard } from '@/components/invoices/InvoicesGuard'
import { InvoiceStatusBadge } from '@/components/invoices/InvoiceStatusBadge'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { useInvoicesAccess } from '@/hooks/access/invoicesAccess'
import { PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, type PaymentCondition } from '@/types/documents'
import { STATUS_FILTER_LABELS, STATUS_FILTERS, type InvoicesTotals, type InvoiceStatusFilter, type InvoiceSummary } from '@/types/invoices'
import styles from './InvoicesListPage.module.css'
import { INVOICES_TITLE, INVOICES_DESCRIPTION, MOCK_BADGE, EMPTY, RANGE_ERROR, SEARCH_PLACEHOLDER, DRAFTS_DONT_COUNT } from '@/constants/invoices'

const t = translator('invoices')
const common = translator('common')
const doc = translator('documents')
const NOT_AVAILABLE = t('listUnavailable')

type InvoiceFilters = { status: InvoiceStatusFilter; paymentCondition: PaymentCondition }
const FILTERS = { status: STATUS_FILTERS, paymentCondition: PAYMENT_CONDITIONS } as const
const DATES = ['from', 'to'] as const
const STATUS_OPTIONS = [{ value: '', label: common('all') }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] }))]
const CONDITION_OPTIONS = [
  { value: '', label: doc('allConditions') }, ...PAYMENT_CONDITIONS.map((value) => ({ value, label: PAYMENT_CONDITION_LABELS[value] })),
]

const COLUMNS: readonly Column<InvoiceSummary>[] = [
  { key: 'number', header: doc('number'), render: (invoice) => <RecordLink to={`/invoices/${invoice.id}`}>{invoice.number}</RecordLink> },
  { key: 'customer', header: doc('customer'), render: (invoice) => invoice.customerName },
  { key: 'issueDate', header: t('issued'), render: (invoice) => formatBusinessDate(invoice.issueDate) },
  { key: 'total', header: doc('total'), align: 'end', render: (invoice) => formatMoney(invoice.total) },
  { key: 'status', header: doc('status'), render: (invoice) => (
    <>
      <InvoiceStatusBadge status={invoice.status} paymentStatus={invoice.paymentStatus} annulled={isAnnulled(invoice)} />
      {/* Accepted is the normal case: only what is missing or must be resolved is shown. */}
      {invoice.electronicStatus && invoice.electronicStatus !== 'ACCEPTED' && <> <ElectronicStatusBadge status={invoice.electronicStatus} /></>}
    </>
  ) },
]

export function InvoicesListRoute() {
  return <InvoicesGuard need="read"><InvoicesListPage /></InvoicesGuard>
}

/** `#facturacion` of the mockup (pages/facturacion.html): list paginated and filtered on the server. */
function InvoicesListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, canSeeTotals, createBlockedReason } = useInvoicesAccess()
  const location = useLocation()
  const list = useListQueryParams<never, InvoiceFilters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const { from, to } = list.dates
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetInvoicesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, ...list.filters, from, to,
  })
  // Creation and record carry it so as to return to the list with the same filters.
  const fromList: FromList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title={INVOICES_TITLE} description={INVOICES_DESCRIPTION}
        actions={<>
          <LinkButton to={QUOTES_PATH}>{t('quotes')}</LinkButton>
          <LinkButton to={RECURRING_PATH}>{t('recurring')}</LinkButton>
          <CreateAction canCreate={canCreate} blockedReason={createBlockedReason} fromList={fromList} />
        </>} />
      {canSeeTotals && <InvoicesSummary summary={rangeError ? undefined : data?.summary ?? undefined} draftsOnly={list.filters.status === 'DRAFT'} />}
      <ListPanel
        caption={t('invoices')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: common('search') }}
        filter={[
          {
            label: doc('status'), value: list.filters.status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as InvoiceStatusFilter)),
          },
          {
            label: doc('condition'), value: list.filters.paymentCondition ?? '', options: CONDITION_OPTIONS,
            onChange: (value) => list.setFilter('paymentCondition', value === '' ? undefined : (value as PaymentCondition)),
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
        // Without the mockup's "Sin conexión al backend": it is only reported when the data is simulated.
        note={featureFlags.mockInvoices && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={COLUMNS}
        rowKey={(invoice) => invoice.id}
        actions={(invoice) => <LinkButton to={`/invoices/${invoice.id}`} state={fromList}>{common('viewDetail')}</LinkButton>}
        data={rangeError ? undefined : data}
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

/**
 * "+ Nueva factura". With `INVOICES_CREATE` but unable to read customers or products, it is not offered and the reason
 * is explained (the server would answer 403 when saving).
 */
function CreateAction({ canCreate, blockedReason, fromList }: { canCreate: boolean; blockedReason: string | null; fromList: FromList }) {
  if (canCreate) return <LinkButton variant="primary" to="/invoices/new" state={fromList}>{t('newInvoiceAction')}</LinkButton>
  return blockedReason ? <p className={styles.blocked} role="note">{blockedReason}</p> : null
}

/**
 * Indicators of **all** the issued invoices in the filter (not only the page). Drafts do not add up: with
 * `status=DRAFT` they arrive as zero, and are shown dimmed with the note.
 */
function InvoicesSummary({ summary, draftsOnly }: { summary: InvoicesTotals | undefined; draftsOnly: boolean }) {
  const formatOptionalMoney = (value: string | undefined) => value && formatMoney(value)
  return (
    <>
      <div className={draftsOnly ? styles.muted : undefined} aria-describedby={draftsOnly ? 'borradores-no-suman' : undefined}>
        <Indicators items={[
          { label: t('invoiced'), value: formatOptionalMoney(summary?.invoiced) },
          { label: doc('collected'), value: formatOptionalMoney(summary?.collected) },
          { label: doc('outstanding'), value: formatOptionalMoney(summary?.outstanding) },
          { label: t('issuedInvoices'), value: summary?.count },
        ]} />
      </div>
      {draftsOnly && <p id="borradores-no-suman" className={styles.note}>{DRAFTS_DONT_COUNT}</p>}
    </>
  )
}
