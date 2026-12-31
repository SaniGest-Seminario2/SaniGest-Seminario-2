import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { ProductsGuard } from '@/features/products/ProductsGuard'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Badge, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetTransfersQuery, type StockTransfer, type StockTransferStatus } from './api/transfersApi'
import { TRANSFER_STATUS_LABELS, TRANSFER_STATUS_TONES, TRANSFER_STATUSES } from './model/transfers'
import { useWarehouses } from './model/useWarehouses'
import { SingleWarehouseNotice } from './SingleWarehouseNotice'

const t = translator('transfers')
const common = translator('common')
const doc = translator('documents')

const PAGE_SIZE = 20
const STATUS_OPTIONS = [
  { value: '', label: t('allStatuses') }, ...TRANSFER_STATUSES.map((value) => ({ value, label: TRANSFER_STATUS_LABELS[value] })),
]

export function TransfersRoute() {
  return <ProductsGuard need="inventory"><TransfersPage /></ProductsGuard>
}

/** Goods sent from one warehouse to another, from the most recent. */
function TransfersPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canAdjustStock } = useProductsAccess()
  const { several, isLoading, nameOf } = useWarehouses(companyId)
  const list = useListQueryParams<StockTransferStatus>({ statuses: TRANSFER_STATUSES })
  const { data, error, isFetching, refetch } = useGetTransfersQuery(
    { companyId, status: list.status, page: list.page, size: PAGE_SIZE }, { refetchOnMountOrArgChange: true })

  const columns: readonly Column<StockTransfer>[] = [
    { key: 'number', header: t('number'), render: (r) => <RecordLink to={`/inventory/transfers/${r.id}`}>{r.number}</RecordLink> },
    { key: 'date', header: doc('date'), render: (r) => formatDateTime(r.sentAt ?? r.createdAt) },
    { key: 'from', header: t('from'), render: (r) => nameOf(r.fromWarehouseId) ?? '—' },
    { key: 'to', header: t('to'), render: (r) => nameOf(r.toWarehouseId) ?? '—' },
    { key: 'lines', header: t('products'), align: 'end', render: (r) => r.lineCount },
    { key: 'status', header: doc('status'), render: (r) => <Badge tone={TRANSFER_STATUS_TONES[r.status]}>{TRANSFER_STATUS_LABELS[r.status]}</Badge> },
  ]
  return (
    <>
      <PageHeader title={t('title')} description={t('description')}
        actions={canAdjustStock && several && <LinkButton variant="primary" to="/inventory/transfers/new">{t('add')}</LinkButton>} />
      {!isLoading && !several && <SingleWarehouseNotice />}
      <ListPanel
        caption={t('title')} columns={columns} rowKey={(r) => r.id}
        filter={{
          label: doc('status'), value: list.status ?? '', options: STATUS_OPTIONS,
          onChange: (value) => list.setStatus(value === '' ? undefined : (value as StockTransferStatus)),
        }}
        data={data} loading={isFetching || isLoading} errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()} onPageChange={list.setPage}
        emptyText={t('none')} noResultsText={common('nothingFound')} filtered={list.hasFilters} />
    </>
  )
}
