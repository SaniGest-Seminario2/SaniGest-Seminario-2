import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { STOCK_STATUS_LABELS, STOCK_STATUSES, type StockStatus } from '@/features/products/model/types'
import { ProductsGuard } from '@/features/products/ProductsGuard'
import { getErrorMessage } from '@/shared/api'
import { ListPanel } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { Alert, Button, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetStockLevelsQuery, type StockLevel, type Warehouse } from './api/inventoryApi'
import { quantityColumns, warehouseColumn } from './model/columns'
import { useWarehouses, warehouseName } from './model/useWarehouses'
import { StockLimitsModal } from './StockLimitsModal'

const t = translator('inventory')
const common = translator('common')
const products = translator('products')

const PAGE_SIZE = 20
const STOCK_OPTIONS = [
  { value: '', label: products('allStock') }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]
const rowKey = (l: StockLevel) => `${l.productId}:${l.warehouseId}`

export function StockLevelsRoute() {
  return <ProductsGuard need="inventory"><StockLevelsPage /></ProductsGuard>
}

function StockLevelsPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canAdjustStock } = useProductsAccess()
  const { several } = useWarehouses(companyId)
  return (
    <>
      <PageHeader title={t('stockTitle')} description={t('stockDescription')}
        actions={(
          <>
            {several && <LinkButton to="/inventory/transfers">{t('transfers')}</LinkButton>}
            <LinkButton to="/inventory/lots">{t('lots')}</LinkButton>
            <LinkButton to="/inventory/serials">{t('serials')}</LinkButton>
            <LinkButton to="/inventory/warehouses">{t('warehouses')}</LinkButton>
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
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canAdjustStock } = useProductsAccess()
  const { warehouses, several, isLoading, nameOf } = useWarehouses(companyId)
  const choosing = several && !warehouse
  const list = useListQueryParams<never, { warehouse: string; stockStatus: StockStatus }>({
    filters: { warehouse: warehouses.map((w) => w.id), stockStatus: STOCK_STATUSES },
  })
  // The warehouse in the URL is only known to be valid once they have loaded.
  const { data, error, isFetching, refetch } = useGetStockLevelsQuery(isLoading ? skipToken : {
    companyId, page: list.page, size: PAGE_SIZE, query: list.q, warehouseId: warehouse?.id ?? list.filters.warehouse, stockStatus: list.filters.stockStatus,
  }, { refetchOnMountOrArgChange: true })
  const [editing, setEditing] = useState<StockLevel | null>(null)
  const [saved, setSaved] = useState(false)

  const columns: readonly Column<StockLevel>[] = [
    { key: 'sku', header: 'SKU', render: (l) => l.sku },
    { key: 'name', header: products('product'), render: (l) => <RecordLink to={`/products/${l.productId}`}>{l.productName}</RecordLink> },
    ...(choosing ? [warehouseColumn(nameOf)] : []),
    ...quantityColumns(data?.items),
  ]
  const stockFilter = {
    label: products('stock'), value: list.filters.stockStatus ?? '', options: STOCK_OPTIONS,
    onChange: (value: string) => list.setFilter('stockStatus', value === '' ? undefined : (value as StockStatus)),
  }
  const warehouseFilter = {
    label: t('warehouse'), value: list.filters.warehouse ?? '',
    options: [{ value: '', label: t('allWarehouses') }, ...warehouses.map((w) => ({ value: w.id, label: warehouseName(w) }))],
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
        actions={canAdjustStock ? (l) => (
          <Button variant="link" onClick={() => { setSaved(false); setEditing(l) }}
            aria-label={t('editLimitsOf', { name: l.productName })}>{t('editLimits')}</Button>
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
