import { skipToken } from '@reduxjs/toolkit/query'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { translator } from '@/shared/i18n'
import { BackLink, PageHeader, type Column } from '@/components/ui'
import { useGetStockLotsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLot } from '@/types/inventory'
import { warehouseColumn } from '@/components/inventory/stockColumns'
import { lotColumn, lotStockColumns } from '@/components/inventory/lotColumns'
import { EXPIRY_FILTERS, expiresUntil, expiryFilterLabel, type ExpiryFilter } from '@/services/inventory/lots'
import { useWarehouses, warehouseName } from '@/hooks/warehouses/useWarehouses'

const t = translator('inventory')
const common = translator('common')
const products = translator('products')

const EXPIRY_OPTIONS = [
  { value: '', label: t('allLots') }, ...EXPIRY_FILTERS.map((value) => ({ value, label: expiryFilterLabel(value) })),
]
const rowKey = (stockLot: StockLot) => `${stockLot.productId}:${stockLot.warehouseId}:${stockLot.lot ?? ''}`

export function LotsRoute() {
  return <ProductsGuard need="inventory"><LotsPage /></ProductsGuard>
}

/** The lots with stock, the ones that expire first at the top. */
function LotsPage() {
  const companyId = useActiveCompanyId() as number
  const { warehouses, several, isLoading, nameOf } = useWarehouses(companyId)
  const { expiryAlertDays } = useDocumentDefaults(companyId)
  const list = useListQueryParams<never, { warehouse: string; expiry: ExpiryFilter }>({
    filters: { warehouse: warehouses.map((warehouse) => warehouse.id), expiry: EXPIRY_FILTERS },
  })
  const { warehouse, expiry } = list.filters
  // The warehouse in the URL is only known to be valid once they have loaded.
  const { data, error, isFetching, refetch } = useGetStockLotsQuery(isLoading ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, query: list.q, warehouseId: warehouse, expiresUntil: expiry && expiresUntil(expiry),
  }, { refetchOnMountOrArgChange: true })

  const columns: readonly Column<StockLot>[] = [
    lotColumn,
    { key: 'name', header: products('product'), render: (lot) => <RecordLink to={`/products/${lot.productId}`}>{lot.productName}</RecordLink> },
    ...(several ? [warehouseColumn(nameOf)] : []),
    ...lotStockColumns(expiryAlertDays),
  ]
  const expiryFilter = {
    label: t('expiry'), value: expiry ?? '', options: EXPIRY_OPTIONS,
    onChange: (value: string) => list.setFilter('expiry', value === '' ? undefined : (value as ExpiryFilter)),
  }
  const warehouseFilter = {
    label: t('warehouse'), value: warehouse ?? '',
    options: [{ value: '', label: t('allWarehouses') }, ...warehouses.map((warehouse) => ({ value: warehouse.id, label: warehouseName(warehouse) }))],
    onChange: (value: string) => list.setFilter('warehouse', value || undefined),
  }
  return (
    <>
      <BackLink to="/inventory" />
      <PageHeader title={t('lots')} description={t('lotsDescription')} />
      <ListPanel
        caption={t('lots')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchLotPlaceholder'), label: t('searchLot') }}
        filter={several ? [warehouseFilter, expiryFilter] : [expiryFilter]}
        columns={columns} rowKey={rowKey} data={data} loading={isFetching || isLoading}
        errorMessage={error ? getErrorMessage(error) : null} onRetry={() => void refetch()} onPageChange={list.setPage}
        emptyText={t('noLots')} noResultsText={common('nothingFound')} filtered={list.hasFilters}
      />
    </>
  )
}
