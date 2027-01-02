import { skipToken } from '@reduxjs/toolkit/query'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetCustomerQuery } from '@/apis/customers/customersApi'
import { useCustomersAccess } from '@/hooks/access/customersAccess'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { BackLink, PageHeader, type Column } from '@/components/ui'
import { useGetStockSerialsQuery } from '@/apis/inventory/inventoryApi'
import type { StockSerial } from '@/types/inventory'
import { purchaseColumn, saleColumn, serialColumn, serialStatusColumn, warrantyColumn } from '@/components/inventory/serialColumns'
import { SERIAL_STATUS_LABELS, SERIAL_STATUSES } from '@/services/inventory/serials'
import { useWarehouses, warehouseName } from '@/hooks/warehouses/useWarehouses'

const t = translator('inventory')
const common = translator('common')
const doc = translator('documents')
const products = translator('products')

const STATUS_OPTIONS = [{ value: '', label: t('allSerials') }, ...SERIAL_STATUSES.map((value) => ({ value, label: SERIAL_STATUS_LABELS[value] }))]
const rowKey = (stockSerial: StockSerial) => `${stockSerial.productId}:${stockSerial.serial}`

export function SerialsRoute() {
  return <ProductsGuard need="inventory"><SerialsPage /></ProductsGuard>
}

/** Where each serial number is and where it came from, also those that were sold. */
function SerialsPage() {
  const companyId = useActiveCompanyId() as number
  const { warehouses, several, isLoading, nameOf } = useWarehouses(companyId)
  const { canRead: canReadCustomers } = useCustomersAccess()
  const list = useListQueryParams<never, { warehouse: string; status: StockSerial['status'] }>({
    filters: { warehouse: warehouses.map((warehouse) => warehouse.id), status: SERIAL_STATUSES },
  })
  const { warehouse, status } = list.filters
  // The warehouse in the URL is only known to be valid once they have loaded.
  const { data, error, isFetching, refetch } = useGetStockSerialsQuery(isLoading ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, query: list.q, warehouseId: warehouse, status,
  }, { refetchOnMountOrArgChange: true })

  const columns: readonly Column<StockSerial>[] = [
    serialColumn,
    { key: 'name', header: products('product'), render: (serial) => <RecordLink to={`/products/${serial.productId}`}>{serial.productName}</RecordLink> },
    serialStatusColumn,
    ...(several ? [{
      key: 'warehouse', header: t('warehouse'),
      render: (stockSerial: StockSerial) => (stockSerial.warehouseId ? nameOf(stockSerial.warehouseId) : stockSerial.status === 'IN_STOCK' ? t('serialInTransit') : '—'),
    }] : []),
    purchaseColumn,
    saleColumn,
    ...(canReadCustomers ? [{
      key: 'customer', header: doc('customer'), render: (stockSerial: StockSerial) => (stockSerial.customerId ? <SerialCustomer companyId={companyId} id={stockSerial.customerId} /> : '—'),
    }] : []),
    warrantyColumn,
  ]
  const statusFilter = {
    label: doc('status'), value: status ?? '', options: STATUS_OPTIONS,
    onChange: (value: string) => list.setFilter('status', value === '' ? undefined : (value as StockSerial['status'])),
  }
  const warehouseFilter = {
    label: t('warehouse'), value: warehouse ?? '',
    options: [{ value: '', label: t('allWarehouses') }, ...warehouses.map((warehouse) => ({ value: warehouse.id, label: warehouseName(warehouse) }))],
    onChange: (value: string) => list.setFilter('warehouse', value || undefined),
  }
  return (
    <>
      <BackLink to="/inventory" />
      <PageHeader title={t('serials')} description={t('serialsDescription')} />
      <ListPanel
        caption={t('serials')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchSerialPlaceholder'), label: t('searchSerial') }}
        filter={several ? [warehouseFilter, statusFilter] : [statusFilter]}
        columns={columns} rowKey={rowKey} data={data} loading={isFetching || isLoading}
        errorMessage={error ? getErrorMessage(error) : null} onRetry={() => void refetch()} onPageChange={list.setPage}
        emptyText={t('noSerials')} noResultsText={common('nothingFound')} filtered={list.hasFilters}
      />
    </>
  )
}

/** The inventory only knows who bought it by their id: until the name arrives, the link leads to the record anyway. */
function SerialCustomer({ companyId, id }: { companyId: number; id: string }) {
  const { data } = useGetCustomerQuery({ companyId, id })
  return <RecordLink to={`/customers/${id}`}>{data?.fullName ?? t('viewCustomer')}</RecordLink>
}
