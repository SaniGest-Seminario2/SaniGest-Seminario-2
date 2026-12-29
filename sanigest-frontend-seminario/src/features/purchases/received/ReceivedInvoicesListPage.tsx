import { useState } from 'react'
import { Link, useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { usePermission } from '@/features/company/usePermission'
import styles from '@/features/shared-ledger/Ledger.module.css'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { useToast } from '@/shared/components/Toast'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetReceivedInvoicesQuery } from './receivedInvoicesApi'
import { ReceivedGuard } from './ReceivedGuard'
import { ReceivedStatusBadge } from './ReceivedStatusBadge'
import { SimulateReceivedModal } from './SimulateReceivedModal'
import { RECEIVED_STATUS_LABELS, RECEIVED_STATUSES, receivedPath, type ReceivedInvoice, type ReceivedStatus } from './types'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const PAGE_SIZE = 20
const STATUS_OPTIONS = [
  { value: '', label: t('allInvoices') }, ...RECEIVED_STATUSES.map((value) => ({ value, label: RECEIVED_STATUS_LABELS[value] })),
]

export function ReceivedInvoicesRoute() {
  return <ReceivedGuard><ReceivedInvoicesListPage /></ReceivedGuard>
}

/** Facturas electrónicas que los proveedores enviaron a la empresa. */
function ReceivedInvoicesListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const canRespond = usePermission('PURCHASES_CREATE')
  const location = useLocation()
  const list = useListQueryParams<ReceivedStatus>({ statuses: RECEIVED_STATUSES })
  const { data, error, isFetching, refetch } = useGetReceivedInvoicesQuery({
    companyId, page: list.page, size: PAGE_SIZE, search: list.q || undefined, status: list.status,
  }, { refetchOnMountOrArgChange: true })
  const [simulating, setSimulating] = useState(false)
  const [toast, showToast] = useToast()
  const from: FromList = { from: location.pathname + location.search }

  const columns: readonly Column<ReceivedInvoice>[] = [
    {
      key: 'issuer', header: doc('supplier'), render: (r) => (
        <>{r.issuerName}<span className={styles.sub}>{formatTaxId(r.issuerTaxId)}</span></>
      ),
    },
    { key: 'ncf', header: 'e-NCF', render: (r) => r.ncf },
    { key: 'date', header: doc('date'), render: (r) => formatBusinessDate(r.issueDate) },
    { key: 'total', header: doc('total'), align: 'end', render: (r) => formatMoney(r.total) },
    { key: 'status', header: t('response'), render: (r) => <ReceivedStatusBadge status={r.status} /> },
    {
      key: 'purchase', header: t('purchase'), render: (r) => (r.purchase
        ? <Link to={`/purchases/${r.purchase.id}`} state={from}>{r.purchase.number}</Link> : t('notRecorded')),
    },
  ]

  return (
    <>
      <PageHeader title={t('receivedInvoices')} description={t('receivedDescription')}
        actions={<>
          <LinkButton to="/purchases">{t('title')}</LinkButton>
          {data?.simulated && canRespond && <Button onClick={() => setSimulating(true)}>{t('receiveTest')}</Button>}
        </>} />
      <ListPanel
        caption={t('receivedInvoices')}
        search={{
          value: list.searchText, onChange: list.setSearchText, placeholder: t('receivedSearch'), label: common('search'),
        }}
        filter={{
          label: t('response'), value: list.status ?? '', options: STATUS_OPTIONS,
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as ReceivedStatus)),
        }}
        columns={columns}
        rowKey={(r) => r.id}
        actions={(r) => <LinkButton to={receivedPath(r.id)} state={from}>{common('viewDetail')}</LinkButton>}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={data?.available === false
          ? t('receivedUnavailable') : t('receivedEmpty')}
        noResultsText={t('receivedNoResults')}
        filtered={list.hasFilters}
        noun={t('invoicesNoun')}
        showTotal
      />
      {simulating && (
        <SimulateReceivedModal companyId={companyId} onClose={() => setSimulating(false)}
          onReceived={(invoice) => { setSimulating(false); showToast(t('invoiceArrived', { ncf: invoice.ncf })) }} />
      )}
      {toast}
    </>
  )
}
