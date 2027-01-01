import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Badge, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetTransfersQuery } from '@/apis/inventory/transfersApi'
import type { StockTransfer, StockTransferStatus } from '@/types/inventory'
import { TRANSFER_STATUS_LABELS, TRANSFER_STATUS_TONES, TRANSFER_STATUSES } from '@/services/inventory/transfers'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { SingleWarehouseNotice } from '@/components/inventory/SingleWarehouseNotice'

const t = translator('transfers')
const common = translator('common')
const doc = translator('documents')

const STATUS_OPTIONS = [
  { value: '', label: t('allStatuses') }, ...TRANSFER_STATUSES.map((value) => ({ value, label: TRANSFER_STATUS_LABELS[value] })),
]

export function TransfersRoute() {
  return <ProductsGuard need="inventory"><TransfersPage /></ProductsGuard>
}

/** Goods sent from one warehouse to another, from the most recent. */
function TransfersPage() {
  const companyId = useActiveCompanyId() as number
  const { canAdjustStock } = useProductsAccess()
  const { several, isLoading, nameOf } = useWarehouses(companyId)
  const list = useListQueryParams<StockTransferStatus>({ statuses: TRANSFER_STATUSES })
  const { data, error, isFetching, refetch } = useGetTransfersQuery(
    { companyId, status: list.status, page: list.page, size: TABLE_PAGE_SIZE }, { refetchOnMountOrArgChange: true })

  const columns: readonly Column<StockTransfer>[] = [
    { key: 'number', header: t('number'), render: (transfer) => <RecordLink to={`/inventory/transfers/${transfer.id}`}>{transfer.number}</RecordLink> },
    { key: 'date', header: doc('date'), render: (transfer) => formatDateTime(transfer.sentAt ?? transfer.createdAt) },
    { key: 'from', header: t('from'), render: (transfer) => nameOf(transfer.fromWarehouseId) ?? '—' },
    { key: 'to', header: t('to'), render: (transfer) => nameOf(transfer.toWarehouseId) ?? '—' },
    { key: 'lines', header: t('products'), align: 'end', render: (transfer) => transfer.lineCount },
    { key: 'status', header: doc('status'), render: (transfer) => <Badge tone={TRANSFER_STATUS_TONES[transfer.status]}>{TRANSFER_STATUS_LABELS[transfer.status]}</Badge> },
  ]
  return (
    <>
      <PageHeader title={t('title')} description={t('description')}
        actions={canAdjustStock && several && <LinkButton variant="primary" to="/inventory/transfers/new">{t('add')}</LinkButton>} />
      {!isLoading && !several && <SingleWarehouseNotice />}
      <ListPanel
        caption={t('title')} columns={columns} rowKey={(transfer) => transfer.id}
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
