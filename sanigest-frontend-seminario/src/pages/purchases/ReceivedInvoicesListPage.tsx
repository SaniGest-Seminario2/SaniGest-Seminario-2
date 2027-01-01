import { useState } from 'react'
import { Link, useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import styles from '@/components/shared-ledger/Ledger.module.css'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { Toast } from '@/components/common/Toast'
import { useToast } from '@/hooks/common/useToast'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatTaxId } from '@/shared/lib/dominicanTaxId'
import { formatMoney } from '@/shared/lib/money'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Button, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetReceivedInvoicesQuery } from '@/apis/purchases/receivedInvoicesApi'
import { ReceivedGuard } from '@/components/purchases/ReceivedGuard'
import { ReceivedStatusBadge } from '@/components/purchases/ReceivedStatusBadge'
import { SimulateReceivedModal } from '@/components/purchases/SimulateReceivedModal'
import { RECEIVED_STATUS_LABELS, RECEIVED_STATUSES, receivedPath, type ReceivedInvoice, type ReceivedStatus } from '@/types/receivedInvoices'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')

const STATUS_OPTIONS = [
  { value: '', label: t('allInvoices') }, ...RECEIVED_STATUSES.map((value) => ({ value, label: RECEIVED_STATUS_LABELS[value] })),
]

export function ReceivedInvoicesRoute() {
  return <ReceivedGuard><ReceivedInvoicesListPage /></ReceivedGuard>
}

/** Electronic invoices the suppliers sent to the company. */
function ReceivedInvoicesListPage() {
  const companyId = useActiveCompanyId() as number
  const canRespond = usePermission('PURCHASES_CREATE')
  const location = useLocation()
  const list = useListQueryParams<ReceivedStatus>({ statuses: RECEIVED_STATUSES })
  const { data, error, isFetching, refetch } = useGetReceivedInvoicesQuery({
    companyId, page: list.page, size: TABLE_PAGE_SIZE, search: list.q || undefined, status: list.status,
  }, { refetchOnMountOrArgChange: true })
  const [simulating, setSimulating] = useState(false)
  const [toast, showToast] = useToast()
  const from: FromList = { from: location.pathname + location.search }

  const columns: readonly Column<ReceivedInvoice>[] = [
    {
      key: 'issuer', header: doc('supplier'), render: (receivedInvoice) => (
        <>{receivedInvoice.issuerName}<span className={styles.sub}>{formatTaxId(receivedInvoice.issuerTaxId)}</span></>
      ),
    },
    { key: 'ncf', header: 'e-NCF', render: (receivedInvoice) => receivedInvoice.ncf },
    { key: 'date', header: doc('date'), render: (receivedInvoice) => formatBusinessDate(receivedInvoice.issueDate) },
    { key: 'total', header: doc('total'), align: 'end', render: (receivedInvoice) => formatMoney(receivedInvoice.total) },
    { key: 'status', header: t('response'), render: (receivedInvoice) => <ReceivedStatusBadge status={receivedInvoice.status} /> },
    {
      key: 'purchase', header: t('purchase'), render: (receivedInvoice) => (receivedInvoice.purchase
        ? <Link to={`/purchases/${receivedInvoice.purchase.id}`} state={from}>{receivedInvoice.purchase.number}</Link> : t('notRecorded')),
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
        rowKey={(receivedInvoice) => receivedInvoice.id}
        actions={(receivedInvoice) => <LinkButton to={receivedPath(receivedInvoice.id)} state={from}>{common('viewDetail')}</LinkButton>}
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
      <Toast {...toast} />
    </>
  )
}
