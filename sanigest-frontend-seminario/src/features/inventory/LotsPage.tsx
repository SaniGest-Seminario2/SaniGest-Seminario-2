import { skipToken } from '@reduxjs/toolkit/query'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { ProductsGuard } from '@/features/products/ProductsGuard'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { translator } from '@/shared/i18n'
import { BackLink, PageHeader, type Column } from '@/shared/ui'
import { useGetStockLotsQuery, type StockLot } from './api/inventoryApi'
import { warehouseColumn } from './model/columns'
import { lotColumn, lotStockColumns } from './model/lotColumns'
import { EXPIRY_FILTERS, expiresUntil, expiryFilterLabel, type ExpiryFilter } from './model/lots'
import { useWarehouses, warehouseName } from './model/useWarehouses'

const t = translator('inventory')
const common = translator('common')
const products = translator('products')

const PAGE_SIZE = 20
const EXPIRY_OPTIONS = [
  { value: '', label: t('allLots') }, ...EXPIRY_FILTERS.map((value) => ({ value, label: expiryFilterLabel(value) })),
]
const rowKey = (l: StockLot) => `${l.productId}:${l.warehouseId}:${l.lot ?? ''}`

export function LotsRoute() {
  return <ProductsGuard need="inventory"><LotsPage /></ProductsGuard>
}

/** The lots with stock, the ones that expire first at the top. */
function LotsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { warehouses, several, isLoading, nameOf } = useWarehouses(companyId)
  const { expiryAlertDays } = useDocumentDefaults(companyId)
  const list = useListQueryParams<never, { warehouse: string; expiry: ExpiryFilter }>({
    filters: { warehouse: warehouses.map((w) => w.id), expiry: EXPIRY_FILTERS },
  })
  const { warehouse, expiry } = list.filters
  // The warehouse in the URL is only known to be valid once they have loaded.
  const { data, error, isFetching, refetch } = useGetStockLotsQuery(isLoading ? skipToken : {
    companyId, page: list.page, size: PAGE_SIZE, query: list.q, warehouseId: warehouse, expiresUntil: expiry && expiresUntil(expiry),
  }, { refetchOnMountOrArgChange: true })

  const columns: readonly Column<StockLot>[] = [
    lotColumn,
    { key: 'name', header: products('product'), render: (l) => <RecordLink to={`/products/${l.productId}`}>{l.productName}</RecordLink> },
    ...(several ? [warehouseColumn(nameOf)] : []),
    ...lotStockColumns(expiryAlertDays),
  ]
  const expiryFilter = {
    label: t('expiry'), value: expiry ?? '', options: EXPIRY_OPTIONS,
    onChange: (value: string) => list.setFilter('expiry', value === '' ? undefined : (value as ExpiryFilter)),
  }
  const warehouseFilter = {
    label: t('warehouse'), value: warehouse ?? '',
    options: [{ value: '', label: t('allWarehouses') }, ...warehouses.map((w) => ({ value: w.id, label: warehouseName(w) }))],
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
