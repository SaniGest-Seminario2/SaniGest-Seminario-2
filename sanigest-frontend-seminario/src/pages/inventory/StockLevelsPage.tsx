import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useModuleEnabled } from '@/hooks/company/useModuleEnabled'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { STOCK_STATUS_LABELS, STOCK_STATUSES, type StockStatus } from '@/types/products'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { getErrorMessage } from '@/errors/apiError'
import { ListPanel } from '@/components/common/ListPanel'
import { RecordLink } from '@/components/common/RecordLink'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import { Alert, Button, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useGetStockLevelsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLevel } from '@/types/inventory'
import type { Warehouse } from '@/types/warehouses'
import { quantityColumns, warehouseColumn } from '@/components/inventory/stockColumns'
import { useWarehouses, warehouseName } from '@/hooks/warehouses/useWarehouses'
import { StockLimitsModal } from '@/components/inventory/StockLimitsModal'

const t = translator('inventory')
const common = translator('common')
const products = translator('products')

const STOCK_OPTIONS = [
  { value: '', label: products('allStock') }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]
const rowKey = (stockLevel: StockLevel) => `${stockLevel.productId}:${stockLevel.warehouseId}`

export function StockLevelsRoute() {
  return <ProductsGuard need="inventory"><StockLevelsPage /></ProductsGuard>
}

function StockLevelsPage() {
  const companyId = useActiveCompanyId() as number
  const { canAdjustStock } = useProductsAccess()
  const { several } = useWarehouses(companyId)
  const hasWarehouses = useModuleEnabled('WAREHOUSES')
  return (
    <>
      <PageHeader title={t('stockTitle')} description={t('stockDescription')}
        actions={(
          <>
            {hasWarehouses && several && <LinkButton to="/inventory/transfers">{t('transfers')}</LinkButton>}
            <LinkButton to="/inventory/lots">{t('lots')}</LinkButton>
            <LinkButton to="/inventory/serials">{t('serials')}</LinkButton>
            {hasWarehouses && <LinkButton to="/inventory/warehouses">{t('warehouses')}</LinkButton>}
            {canAdjustStock && <LinkButton to="/products/count">{products('stockCount')}</LinkButton>}
          </>
        )} />
      <StockLevelsList />
    </>
  )
}

/**
 * Stock of each product in each warehouse, with what invoices in progress have set aside. With `warehouse`, only that
 * one, without its filter or its column.
 */
export function StockLevelsList({ warehouse }: { warehouse?: Warehouse }) {
  const companyId = useActiveCompanyId() as number
  const { canAdjustStock } = useProductsAccess()
  const { warehouses, several, isLoading, nameOf } = useWarehouses(companyId)
  const choosing = several && !warehouse
  const list = useListQueryParams<never, { warehouse: string; stockStatus: StockStatus }>({
    filters: { warehouse: warehouses.map((warehouse) => warehouse.id), stockStatus: STOCK_STATUSES },
  })
  // The warehouse in the URL is only known to be valid once they have loaded.
  const { data, error, isFetching, refetch } = useGetStockLevelsQuery(isLoading ? skipToken : {
    companyId, page: list.page, size: TABLE_PAGE_SIZE, query: list.q, warehouseId: warehouse?.id ?? list.filters.warehouse, stockStatus: list.filters.stockStatus,
  }, { refetchOnMountOrArgChange: true })
  const [editing, setEditing] = useState<StockLevel | null>(null)
  const [saved, setSaved] = useState(false)

  const columns: readonly Column<StockLevel>[] = [
    { key: 'sku', header: 'SKU', render: (level) => level.sku },
    { key: 'name', header: products('product'), render: (level) => <RecordLink to={`/products/${level.productId}`}>{level.productName}</RecordLink> },
    ...(choosing ? [warehouseColumn(nameOf)] : []),
    ...quantityColumns(data?.items),
  ]
  const stockFilter = {
    label: products('stock'), value: list.filters.stockStatus ?? '', options: STOCK_OPTIONS,
    onChange: (value: string) => list.setFilter('stockStatus', value === '' ? undefined : (value as StockStatus)),
  }
  const warehouseFilter = {
    label: t('warehouse'), value: list.filters.warehouse ?? '',
    options: [{ value: '', label: t('allWarehouses') }, ...warehouses.map((warehouse) => ({ value: warehouse.id, label: warehouseName(warehouse) }))],
    onChange: (value: string) => list.setFilter('warehouse', value || undefined),
  }

  return (
    <>
      {saved && <Alert variant="success">{common('changesSaved')}</Alert>}
      <ListPanel
        caption={t('stockTitle')}
        search={{ value: list.searchText, onChange: list.setSearchText, placeholder: t('searchPlaceholder'), label: products('searchProduct') }}
        filter={choosing ? [warehouseFilter, stockFilter] : [stockFilter]}
        columns={columns} rowKey={rowKey}
        actions={canAdjustStock ? (level) => (
          <Button variant="link" onClick={() => { setSaved(false); setEditing(level) }}
            aria-label={t('editLimitsOf', { name: level.productName })}>{t('editLimits')}</Button>
        ) : undefined}
        data={data} loading={isFetching || isLoading} errorMessage={error ? getErrorMessage(error) : null}
        onRetry={() => void refetch()} onPageChange={list.setPage}
        emptyText={t(warehouse ? 'emptyWarehouse' : 'noStock')} noResultsText={common('nothingFound')} filtered={list.hasFilters}
      />
      {editing && (
        <StockLimitsModal companyId={companyId} level={editing} warehouse={several ? nameOf(editing.warehouseId) : null}
          onClose={() => setEditing(null)} onSaved={() => { setEditing(null); setSaved(true) }} />
      )}
    </>
  )
}
