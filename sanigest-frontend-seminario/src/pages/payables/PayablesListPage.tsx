import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { SupplierPicker } from '@/components/suppliers/SupplierPicker'
import { PURCHASE_TYPE_LABELS } from '@/types/purchases'
import { PURCHASE_TYPES, type PurchaseType } from '@/types/documents'
import { AgingIndicators } from '@/components/shared-ledger/AgingIndicators'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import { hasBalance } from '@/services/shared-ledger/aging'
import { IMPORT_OPENING, OPENING_BALANCE } from '@/services/shared-ledger/openingBalance'
import { overdueText } from '@/constants/sharedLedger'
import {
  AGING_BUCKETS, AGING_LABELS, STATUS_FILTER_LABELS, STATUS_FILTERS, type AgingBucket, type LedgerStatusFilter,
} from '@/types/sharedLedger'
import { useUuidParam } from '@/hooks/shared-ledger/useUuidParam'
import styles from '@/components/shared-ledger/Ledger.module.css'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { getErrorMessage } from '@/errors/apiError'
import { RecordLink } from '@/components/common/RecordLink'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, Button, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetPayablesQuery } from '@/apis/payables/payablesApi'
import { usePayablesAccess } from '@/hooks/access/payablesAccess'
import { conceptText, registeredToast, ALREADY_PAID, PAY_TITLE, PAYABLES_TITLE, PAYABLES_DESCRIPTION, MOCK_BADGE, EMPTY, NO_RESULTS, RANGE_ERROR, SEARCH_PLACEHOLDER, INCLUDE_PAID } from '@/constants/payables'
import type { PayableSummary } from '@/types/payables'
import { PayablesGuard } from '@/components/payables/PayablesGuard'
import { PurchaseLink } from '@/components/payables/PurchaseLink'
import { RegisterSupplierPaymentModal } from '@/components/payables/RegisterSupplierPaymentModal'

const t = translator('payables')
const common = translator('common')
const doc = translator('documents')

const NOT_AVAILABLE = t('listUnavailable')

type PayableFilters = { status: LedgerStatusFilter; aging: AgingBucket; type: PurchaseType; includePaid: 'true' }
const FILTERS = { status: STATUS_FILTERS, aging: AGING_BUCKETS, type: PURCHASE_TYPES, includePaid: ['true'] } as const
const DATES = ['from', 'to'] as const
const STATUS_OPTIONS = [{ value: '', label: common('all') }, ...STATUS_FILTERS.map((value) => ({ value, label: STATUS_FILTER_LABELS[value] }))]
const AGING_OPTIONS = [{ value: '', label: doc('anyAging') }, ...AGING_BUCKETS.map((value) => ({ value, label: AGING_LABELS[value] }))]

export function PayablesListRoute() {
  return <PayablesGuard><PayablesListPage /></PayablesGuard>
}

/** `#pagar` of the mockup (pages/pagar.html): list paginated and filtered on the server, like Cuentas por cobrar. */
function PayablesListPage() {
  const companyId = useActiveCompanyId() as number
  const { canPay, readableTypes } = usePayablesAccess()
  const { canRead: canPickSupplier } = useSuppliersAccess()
  const location = useLocation()
  const list = useListQueryParams<never, PayableFilters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [supplierId, setSupplierId] = useUuidParam('supplierId')
  const { from, to } = list.dates
  const { status, aging, includePaid } = list.filters
  // A type they cannot read (e.g. from someone else's link) is ignored: the server would not give them those rows.
  const type = list.filters.type && readableTypes.includes(list.filters.type) ? list.filters.type : undefined
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const { data, error, isFetching, refetch } = useGetPayablesQuery(rangeError ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, status, aging, type, supplierId, from, to,
    includePaid: !status && includePaid === 'true',
  })
  const [paying, setPaying] = useState<string | null>(null)
  const [toast, showToast] = useToast()
  const fromList: FromList = { from: location.pathname + location.search }
  const typeOptions = [{ value: '', label: t('allTypes') }, ...readableTypes.map((value) => ({ value, label: PURCHASE_TYPE_LABELS[value] }))]

  const columns: readonly Column<PayableSummary>[] = [
    { key: 'supplier', header: doc('supplier'), render: (payable) => <RecordLink to={`/payables/${payable.purchaseId}`}>{payable.supplierName}</RecordLink> },
    {
      key: 'concept', header: doc('concept'), render: (payable) => (
        <>
          {payable.openingBalance ? OPENING_BALANCE : conceptText(payable.concept, payable.lineCount)}
          <span className={styles.sub}>
            {payable.openingBalance ? payable.purchaseNumber
              : <PurchaseLink purchaseId={payable.purchaseId} type={payable.type} state={fromList}>{payable.purchaseNumber}</PurchaseLink>}
            {payable.supplierInvoiceNumber && <> · {payable.supplierInvoiceNumber}</>}
          </span>
        </>
      ),
    },
    {
      key: 'dueDate', header: doc('due'), render: (payable) => (
        <>{formatBusinessDate(payable.dueDate)}{payable.daysOverdue > 0 && <span className={styles.overdue}>{overdueText(payable.daysOverdue)}</span>}</>
      ),
    },
    { key: 'total', header: doc('originalAmount'), align: 'end', render: (payable) => formatMoney(payable.total) },
    { key: 'balance', header: doc('balance'), align: 'end', render: (payable) => formatMoney(payable.balance) },
    { key: 'status', header: doc('status'), render: (payable) => <LedgerStatusBadge paymentStatus={payable.paymentStatus} daysOverdue={payable.daysOverdue} /> },
  ]

  return (
    <>
      <PageHeader title={PAYABLES_TITLE} description={PAYABLES_DESCRIPTION}
        actions={(
          <>
            {canPay && <LinkButton to="/payables/import" state={fromList}>{IMPORT_OPENING}</LinkButton>}
            <LinkButton to="/payables/by-supplier">{t('agingBySupplier')}</LinkButton>
          </>
        )} />
      <AgingIndicators summary={rangeError ? undefined : data?.summary} paidLabel={t('paidInPeriod')}
        paidInRange={rangeError ? undefined : data?.summary.paidInRange} aging={aging}
        onAging={(bucket) => list.setFilter('aging', bucket === aging ? undefined : bucket)} />
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: common('search') }}
        filter={[
          {
            label: doc('status'), value: status ?? '', options: STATUS_OPTIONS,
            onChange: (value) => list.setFilter('status', value === '' ? undefined : (value as LedgerStatusFilter)),
          },
          {
            label: doc('agingFilter'), value: aging ?? '', options: AGING_OPTIONS,
            onChange: (value) => list.setFilter('aging', value === '' ? undefined : (value as AgingBucket)),
          },
          {
            label: common('type'), value: type ?? '', options: typeOptions,
            onChange: (value) => list.setFilter('type', value === '' ? undefined : (value as PurchaseType)),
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
            {canPickSupplier && (
              <div className={styles.customerFilter}>
                <SupplierPicker companyId={companyId} value={supplierId ?? ''} label={doc('supplier')} emptyLabel={t('allSuppliers')}
                  currentName={data?.items.find((payable) => payable.supplierId === supplierId)?.supplierName ?? null}
                  onChange={(id) => setSupplierId(id || undefined)} />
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
        note={featureFlags.mockPayables && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={columns}
        rowKey={(payable) => payable.purchaseId}
        actions={(payable) => (
          <ListRowActions>
            <LinkButton to={`/payables/${payable.purchaseId}`} state={fromList}>{common('viewDetail')}</LinkButton>
            {canPay && hasBalance(payable.balance) && (
              <Button variant="primary" onClick={() => setPaying(payable.purchaseId)}>{PAY_TITLE}</Button>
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
        filtered={list.hasFilters || supplierId !== undefined}
        showTotal
      />
      <RegisterSupplierPaymentModal purchaseId={paying} onClose={() => setPaying(null)} onRegistered={(count) => showToast(registeredToast(count))}
        onAlreadyPaid={() => showToast(ALREADY_PAID)} />
      <Toast {...toast} />
    </>
  )
}
