import { useState } from 'react'
import { useLocation, useSearchParams } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { CustomerPicker } from '@/components/customers/CustomerPicker'
import { isAnnulled } from '@/services/invoices/creditNotes'
import { LedgerStatusBadge } from '@/components/shared-ledger/LedgerStatusBadge'
import { useUuidParam } from '@/hooks/shared-ledger/useUuidParam'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Alert, Badge, Button, LinkButton, PageHeader, type Column } from '@/components/ui'
import { salesApi, useGetSalesQuery } from '@/apis/sales/salesApi'
import { collectSales, CSV_PAGE_SIZE, downloadCsv, salesCsv, tooManyRows } from '@/services/sales/salesCsv'
import { DEFAULT_PERIOD, PERIOD_LABELS, PERIODS, periodOf, periodRange, type Period } from '@/services/sales/period'
import { useSalesAccess } from '@/hooks/access/salesAccess'
import {
  PAYMENT_CONDITION_LABELS, PAYMENT_CONDITIONS, PAYMENT_STATUS_LABELS, PAYMENT_STATUSES,
  type PaymentCondition, type PaymentStatus, type Sale, type SalesListParams,
} from '@/types/sales'
import { SalesGuard } from '@/components/sales/SalesGuard'
import ledger from '@/components/shared-ledger/Ledger.module.css'
import { locale, translator } from '@/shared/i18n'
import styles from './Sales.module.css'
import { SALES_TITLE, SALES_DESCRIPTION, SEARCH_PLACEHOLDER, EMPTY, RANGE_ERROR, MOCK_BADGE, EXPORT_LABEL, EXPORT_FAILED } from '@/constants/sales'

const t = translator('sales')
const common = translator('common')
const doc = translator('documents')
const CUSTOM_PERIOD = t('customPeriod')
const NOT_AVAILABLE = t('unavailable')

type SaleFilters = { paymentCondition: PaymentCondition; paymentStatus: PaymentStatus }
const FILTERS = { paymentCondition: PAYMENT_CONDITIONS, paymentStatus: PAYMENT_STATUSES } as const
const DATES = ['from', 'to'] as const

export function SalesListRoute() {
  return <SalesGuard><SalesListPage /></SalesGuard>
}

/**
 * `#ventas` of the mockup (pages/ventas.html): issued invoices, collected or not. Read-only. Filters in the URL;
 * without `from` or `to` the period is the current month. The indicators are the server's `summary`, never a local
 * calculation.
 */
function SalesListPage() {
  const companyId = useActiveCompanyId() as number
  const dispatch = useAppDispatch()
  const { canOpenInvoice, canExport } = useSalesAccess()
  const canPickCustomer = usePermission('CUSTOMERS_READ')
  const location = useLocation()
  const [, setParams] = useSearchParams()
  const list = useListQueryParams<never, SaleFilters, (typeof DATES)[number]>({ filters: FILTERS, dates: DATES })
  const [customerId, setCustomerId] = useUuidParam('customerId')
  const [exporting, setExporting] = useState(false)
  const [exportError, setExportError] = useState<string | null>(null)

  const now = new Date()
  const usingDefault = list.dates.from === undefined && list.dates.to === undefined
  const { from, to } = usingDefault ? periodRange(DEFAULT_PERIOD, now) : list.dates
  const period = periodOf({ from, to }, now)
  const { paymentCondition, paymentStatus } = list.filters
  const rangeError = from && to && from > to ? RANGE_ERROR : null
  const params: Omit<SalesListParams, 'page' | 'size'> = {
    companyId, search: list.q || undefined, from, to, paymentCondition, paymentStatus, customerId,
  }
  const { data, error, isFetching, refetch } = useGetSalesQuery(
    { ...params, page: list.page, size: TABLE_PAGE_SIZE },
    { skip: Boolean(rangeError) },
  )
  const shown = rangeError ? undefined : data
  const fromList: FromList = { from: location.pathname + location.search }

  /** Both limits at once (two `setDate` in a row would overwrite each other). */
  const setRange = (range: { from?: string; to?: string }) => setParams((current) => {
    const next = new URLSearchParams(current)
    for (const key of DATES) {
      const value = range[key]
      if (value) next.set(key, value)
      else next.delete(key)
    }
    next.delete('page')
    return next
  })
  // When one limit changes the other is kept, even if it was the default period's.
  const setBound = (name: 'from' | 'to', value: string) => setRange({ from, to, [name]: value || undefined })

  async function exportCsv() {
    setExporting(true)
    setExportError(null)
    try {
      const result = await collectSales((page) =>
        dispatch(salesApi.endpoints.getSales.initiate({ ...params, page, size: CSV_PAGE_SIZE }, { subscribe: false, forceRefetch: true })).unwrap())
      if (!result.ok) setExportError(tooManyRows(result.total))
      else downloadCsv(t('fileName', { from: from ?? t('fileStart'), to: to ?? t('fileToday') }), salesCsv(result.rows))
    } catch {
      setExportError(EXPORT_FAILED)
    } finally {
      setExporting(false)
    }
  }

  const columns: readonly Column<Sale>[] = [
    { key: 'invoice', header: doc('invoice'), render: (sale) => <>{sale.number}<span className={ledger.sub}>{sale.ncf}</span></> },
    { key: 'customer', header: doc('customer'), render: (sale) => sale.customerName },
    { key: 'date', header: doc('date'), render: (sale) => formatBusinessDate(sale.issueDate) },
    { key: 'condition', header: doc('condition'), render: (sale) => PAYMENT_CONDITION_LABELS[sale.paymentCondition] },
    { key: 'total', header: doc('total'), align: 'end', render: (sale) => formatMoney(sale.total) },
    { key: 'status', header: doc('paymentStatus'), render: (sale) => <LedgerStatusBadge paymentStatus={sale.paymentStatus} daysOverdue={0} annulled={isAnnulled(sale)} /> },
  ]
  const summary = shown?.summary

  return (
    <>
      <PageHeader title={SALES_TITLE} description={SALES_DESCRIPTION} />
      <Indicators items={[
        { label: t('totalSold'), value: summary && formatMoney(summary.total) },
        { label: t('cash'), value: summary && formatMoney(summary.cash) },
        { label: t('credit'), value: summary && formatMoney(summary.credit) },
        { label: t('operations'), value: summary && new Intl.NumberFormat(locale).format(summary.count) },
        { label: t('averageTicket'), value: summary && formatMoney(summary.averageTicket) },
        { label: t('balanceDue'), value: summary && formatMoney(summary.outstanding) },
      ]} />
      <ListPanel
        caption={t('title')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: SEARCH_PLACEHOLDER, label: t('searchLabel') }}
        filter={[]}
        extraFilters={(
          <>
            <select aria-label={t('period')} value={period ?? ''}
              onChange={(event) => event.target.value && setRange(periodRange(event.target.value as Period, new Date()))}>
              {period === null && <option value="">{CUSTOM_PERIOD}</option>}
              {PERIODS.map((part) => <option key={part} value={part}>{PERIOD_LABELS[part]}</option>)}
            </select>
            <label>{common('from')} <input type="date" value={from ?? ''} max={to} onChange={(event) => setBound('from', event.target.value)} /></label>
            <label>{common('to')} <input type="date" value={to ?? ''} min={from} onChange={(event) => setBound('to', event.target.value)} /></label>
            <select aria-label={doc('paymentCondition')} value={paymentCondition ?? ''}
              onChange={(event) => list.setFilter('paymentCondition', (event.target.value || undefined) as PaymentCondition | undefined)}>
              <option value="">{doc('allConditions')}</option>
              {PAYMENT_CONDITIONS.map((condition) => <option key={condition} value={condition}>{PAYMENT_CONDITION_LABELS[condition]}</option>)}
            </select>
            <select aria-label={doc('paymentStatus')} value={paymentStatus ?? ''}
              onChange={(event) => list.setFilter('paymentStatus', (event.target.value || undefined) as PaymentStatus | undefined)}>
              <option value="">{t('allStatuses')}</option>
              {PAYMENT_STATUSES.map((text) => <option key={text} value={text}>{PAYMENT_STATUS_LABELS[text]}</option>)}
            </select>
            {canPickCustomer && (
              <div className={ledger.customerFilter}>
                <CustomerPicker companyId={companyId} value={customerId ?? ''} required={false} emptyLabel={t('allCustomers')}
                  currentName={data?.items.find((sale) => sale.customerId === customerId)?.customerName ?? null}
                  onChange={(id) => setCustomerId(id || undefined)} />
              </div>
            )}
            {canExport && (
              <Button variant="secondary" onClick={() => void exportCsv()} loading={exporting} loadingText={common('exporting')}
                disabled={Boolean(rangeError) || !shown || shown.totalElements === 0}>{EXPORT_LABEL}</Button>
            )}
          </>
        )}
        filterError={rangeError}
        note={featureFlags.mockSales && <Badge tone="info">{MOCK_BADGE}</Badge>}
        columns={columns}
        rowKey={(sale) => sale.invoiceId}
        actions={(sale) => (
          <ListRowActions>
            {/* With the invoice's record available it is not duplicated: that one is opened; if not, the sale's own record. */}
            <LinkButton to={canOpenInvoice ? `/invoices/${sale.invoiceId}` : `/sales/${sale.invoiceId}`} state={fromList}>{common('viewDetail')}</LinkButton>
          </ListRowActions>
        )}
        data={shown}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={EMPTY}
        noResultsText={EMPTY}
        filtered
        showTotal
      />
      {exportError && <div className={styles.notice}><Alert variant="error">{exportError}</Alert></div>}
    </>
  )
}
