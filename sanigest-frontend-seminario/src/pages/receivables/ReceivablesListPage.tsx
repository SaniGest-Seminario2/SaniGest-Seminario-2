import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { CustomerPicker } from '@/components/customers/CustomerPicker'
import { getErrorMessage } from '@/errors/apiError'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { RecordLink } from '@/components/common/RecordLink'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, Button, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetReceivablesQuery } from '@/apis/receivables/receivablesApi'
import { AgingIndicators } from '@/components/shared-ledger/AgingIndicators'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { IMPORT_OPENING, OPENING_BALANCE } from '@/services/shared-ledger/openingBalance'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import { useUuidParam } from '@/hooks/shared-ledger/useUuidParam'
import { AutomaticReminders } from '@/components/receivables/AutomaticReminders'
import { InvoiceLink } from '@/components/receivables/InvoiceLink'
import { hasBalance } from '@/services/receivables/aging'
import { useReceivablesAccess } from '@/hooks/access/receivablesAccess'
import {
  AGING_BUCKETS, AGING_LABELS, STATUS_FILTER_LABELS, STATUS_FILTERS,
  type AgingBucket, type ReceivableStatusFilter, type ReceivableSummary,
} from '@/types/receivables'
import { overdueText, registeredToast, ALREADY_PAID, RECEIVABLES_TITLE, RECEIVABLES_DESCRIPTION, MOCK_BADGE, EMPTY, NO_RESULTS, RANGE_ERROR, SEARCH_PLACEHOLDER, INCLUDE_PAID } from '@/constants/receivables'
import { ReceivablesGuard } from '@/components/receivables/ReceivablesGuard'
import { RegisterPaymentModal } from '@/components/receivables/RegisterPaymentModal'
import styles from '@/components/shared-ledger/Ledger.module.css'
import { translator } from '@/shared/i18n'

const t = translator('receivables')
const common = translator('common')
const doc = translator('documents')

const NOT_AVAILABLE = t('listUnavailable')

type ReceivableFilters = { status: ReceivableStatusFilter; aging: AgingBucket; includePaid: 'true' }
const FILTERS = { status: STATUS_FILTERS, aging: AGING_BUCKETS, includePaid: ['true'] } as const
const DATES = ['from', 'to'] as const
const STATUS_OPTIONS = [{ value: '', label: common('all') }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] }))]
const AGING_OPTIONS = [{ value: '', label: doc('anyAging') }, ...AGING_BUCKETS.map((value) => ({ value, label: AGING_LABELS[value] }))]

export function ReceivablesListRoute() {
  return <ReceivablesGuard><ReceivablesListPage /></ReceivablesGuard>
}

/** `#cobrar` of the mockup (pages/cobrar.html): list paginated and filtered on the server. */
function ReceivablesListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCollect, canImport, canManage } = useReceivablesAccess()
  const canPickCustomer = usePermission('CUSTOMERS_READ')
  const location = useLocation()
  const list = useListQueryParams<never, ReceivableFilters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [customerId, setCustomerId] = useUuidParam('customerId')
  const { from, to } = list.dates
  const { status, aging, includePaid } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetReceivablesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, status, aging, customerId, from, to,
    includePaid: !status && includePaid === 'true',
  })
  const [paying, setPaying] = useState<string | null>(null)
  const [toast, showToast] = useToast()
  const fromList: FromList = { from: location.pathname + location.search }

  const columns: readonly Column<ReceivableSummary>[] = [
    { key: 'customer', header: doc('customer'), render: (receivable) => <RecordLink to={`/receivables/${receivable.invoiceId}`}>{receivable.customerName}</RecordLink> },
    {
      key: 'document', header: doc('document'), render: (receivable) => (
        <>
          {receivable.openingBalance ? receivable.invoiceNumber : <InvoiceLink invoiceId={receivable.invoiceId} state={fromList}>{receivable.invoiceNumber}</InvoiceLink>}
          <span className={styles.sub}>{receivable.openingBalance ? OPENING_BALANCE : receivable.ncf}</span>
        </>
      ),
    },
    {
      key: 'dueDate', header: doc('due'), render: (receivable) => (
        <>{formatBusinessDate(receivable.dueDate)}{receivable.daysOverdue > 0 && <span className={styles.overdue}>{overdueText(receivable.daysOverdue)}</span>}</>
      ),
    },
    { key: 'total', header: doc('originalAmount'), align: 'end', render: (receivable) => formatMoney(receivable.total) },
    { key: 'balance', header: doc('balance'), align: 'end', render: (receivable) => formatMoney(receivable.balance) },
    { key: 'status', header: doc('status'), render: (receivable) => <LedgerStatusBadge paymentStatus={receivable.paymentStatus} daysOverdue={receivable.daysOverdue} annulled={isAnnulled(receivable)} /> },
  ]

  return (
    <>
      <PageHeader title={RECEIVABLES_TITLE} description={RECEIVABLES_DESCRIPTION}
        actions={(
          <>
            {canImport && <LinkButton to="/receivables/import" state={fromList}>{IMPORT_OPENING}</LinkButton>}
            {canManage && <AutomaticReminders companyId={companyId} onSaved={showToast} />}
            <LinkButton to="/receivables/by-customer">{t('agingByCustomer')}</LinkButton>
          </>
        )} />
      <AgingIndicators summary={rangeError ? undefined : data?.summary} paidLabel={t('collectedInPeriod')}
        paidInRange={rangeError ? undefined : data?.summary.collectedInRange} aging={aging}
        onAging={(bucket) => list.setFilter('aging', bucket === aging ? undefined : bucket)} />
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: common('search') }}
        filter={[
          {
            label: doc('status'), value: status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as ReceivableStatusFilter)),
          },
          {
            label: doc('agingFilter'), value: aging ?? '', options: AGING_OPTIONS,
            onChange: (value) => list.setFilter('aging', value === '' ? undefined : (value as AgingBucket)),
          },
        ]}
        extraFilters={(
          <>
            <label className={styles.check}>
              {/* With a chosen status it does not apply: "Pagada" already shows them and the others exclude them. */}
              <input type="checkbox" checked={status === 'PAID' || (!status && includePaid === 'true')} disabled={status !== undefined}
                onChange={(event) => list.setFilter('includePaid', event.target.checked ? 'true' : undefined)} />
              {INCLUDE_PAID}
            </label>
            {canPickCustomer && (
              <div className={styles.customerFilter}>
                <CustomerPicker companyId={companyId} value={customerId ?? ''} required={false} emptyLabel={t('allCustomers')}
                  currentName={data?.items.find((receivable) => receivable.customerId === customerId)?.customerName ?? null}
                  onChange={(id) => setCustomerId(id || undefined)} />
              </div>
            )}
            <label>{common('from')} <input type="date" value={from ?? ''} max={to}
              onChange={(event) => list.setDate('from', event.target.value || undefined)} /></label>
            <label>{common('to')} <input type="date" value={to ?? ''} min={from}
              onChange={(event) => list.setDate('to', event.target.value || undefined)} /></label>
          </>
        )}
        filterError={rangeError}
        // Without the mockup's "Sin conexión al backend": it is only reported when the data is simulated.
        note={featureFlags.mockReceivables && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={columns}
        rowKey={(receivable) => receivable.invoiceId}
        actions={(receivable) => (
          <ListRowActions>
            <LinkButton to={`/receivables/${receivable.invoiceId}`} state={fromList}>{common('viewDetail')}</LinkButton>
            {canCollect && hasBalance(receivable.balance) && (
              <Button variant="primary" onClick={() => setPaying(receivable.invoiceId)}>{t('collect')}</Button>
            )}
          </ListRowActions>
        )}
        data={rangeError ? undefined : data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={EMPTY}
        noResultsText={NO_RESULTS}
        filtered={list.hasFilters || customerId !== undefined}
        showTotal
      />
      <RegisterPaymentModal invoiceId={paying} onClose={() => setPaying(null)} onRegistered={(count) => showToast(registeredToast(count))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      <Toast {...toast} />
    </>
  )
}
