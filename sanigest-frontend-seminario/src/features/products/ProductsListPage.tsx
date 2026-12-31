import { useLocation } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage } from '@/shared/api'
import { Indicators } from '@/shared/components/Indicators'
import { ListPanel, ListRowActions } from '@/shared/components/ListPanel'
import { RecordLink } from '@/shared/components/RecordLink'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import type { FromList } from '@/shared/lib/recordNavigation'
import { Badge, LinkButton, PageHeader, type Column } from '@/shared/ui'
import { useGetProductsQuery, useGetProductsSummaryQuery } from './api/productsApi'
import { useProductsAccess } from './model/productsAccess'
import {
  PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_TYPES, STOCK_STATUS_LABELS, STOCK_STATUSES,
  type ProductListItem, type ProductType, type StockStatus,
} from './model/types'
import { ProductsGuard } from './ProductsGuard'
import styles from './ProductsListPage.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

const PRODUCTS_PAGE_SIZE = 20
const NOT_AVAILABLE = t('listUnavailable')
const EMPTY = '—'
const STOCK_CLASSES: Readonly<Record<StockStatus, string>> = {
  AVAILABLE: styles.ok, AT_MINIMUM: styles.minimum, LOW: styles.low, OUT_OF_STOCK: styles.low,
}

type ProductFilters = { type: ProductType; stockStatus: StockStatus; withoutCost: 'true' }
const FILTERS = { type: PRODUCT_TYPES, stockStatus: STOCK_STATUSES, withoutCost: ['true'] } as const
const COST_OPTIONS = [{ value: '', label: t('anyCost') }, { value: 'true', label: t('withoutCost') }]
const TYPE_OPTIONS = [
  { value: '', label: t('allTypes') }, ...PRODUCT_TYPES.map((value) => ({ value, label: PRODUCT_TYPE_LABELS[value] })),
]
const STOCK_OPTIONS = [
  { value: '', label: t('allStock') }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]

/** Inactive rules; after that, whatever stock is missing. */
function statusTone({ status, stockStatus }: ProductListItem) {
  if (status !== 'ACTIVE') return 'neutral'
  if (stockStatus === 'LOW' || stockStatus === 'OUT_OF_STOCK') return 'danger'
  return stockStatus === 'AT_MINIMUM' ? 'warning' : 'success'
}

const COLUMNS: readonly Column<ProductListItem>[] = [
  { key: 'sku', header: 'SKU', render: (p) => <span className={styles.sku}>{p.sku}</span> },
  { key: 'name', header: t('item'), render: (p) => <RecordLink to={`/products/${p.id}`}>{p.name}</RecordLink> },
  { key: 'type', header: common('type'), render: (p) => PRODUCT_TYPE_LABELS[p.type] },
  { key: 'cost', header: t('cost'), align: 'end', render: (p) => (p.cost === null ? EMPTY : formatMoney(p.cost)) },
  { key: 'price', header: t('priceBeforeTax'), align: 'end', render: (p) => formatMoney(p.price) },
  { key: 'minStock', header: t('minStock'), align: 'end', render: (p) => (p.minStock === null ? EMPTY : formatQuantity(p.minStock)) },
  {
    key: 'currentStock', header: t('currentStock'), align: 'end',
    render: (p) => (
      <span className={p.stockStatus ? STOCK_CLASSES[p.stockStatus] : styles.none}>
        {p.currentStock === null ? EMPTY : formatQuantity(p.currentStock)}
      </span>
    ),
  },
  {
    key: 'status', header: doc('status'),
    render: (p) => (
      <Badge tone={statusTone(p)}>
        {[PRODUCT_STATUS_LABELS[p.status], p.stockStatus && STOCK_STATUS_LABELS[p.stockStatus]].filter(Boolean).join(' · ')}
      </Badge>
    ),
  },
]

const COLUMNS_WITHOUT_COST = COLUMNS.filter((c) => c.key !== 'cost')

export function ProductsListRoute() {
  return <ProductsGuard need="read"><ProductsListPage /></ProductsGuard>
}

/** `#listado-articulos` of the mockup (pages/productos.html): indicators and list with the server's filters. */
function ProductsListPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canCreate, canUpdate, canSeeCosts, canAdjustStock } = useProductsAccess()
  const location = useLocation()
  const list = useListQueryParams<never, ProductFilters>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetProductsQuery({
    companyId, page: list.page, size: PRODUCTS_PAGE_SIZE, q: list.q || undefined, type: list.filters.type, stockStatus: list.filters.stockStatus,
    withoutCost: canSeeCosts && list.filters.withoutCost === 'true' ? true : undefined,
  })
  // Creation, record and edit carry it so as to return to the list with the same filters.
  const from: FromList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title={t('title')} description={t('listDescription')}
        actions={(canCreate || canAdjustStock) && (
          <>
            {canAdjustStock && <LinkButton to="/products/count">{t('stockCount')}</LinkButton>}
            {canCreate && <LinkButton to="/products/import" state={from}>{common('importExcel')}</LinkButton>}
            {canCreate && <LinkButton variant="primary" to="/products/new" state={from}>{t('addNew')}</LinkButton>}
          </>
        )} />
      <Summary companyId={companyId} />
      <ListPanel
        caption={t('title')}
        search={{
          value: list.searchText, onChange: list.setSearchText, placeholder: t('searchPlaceholder'), label: t('searchItem'),
        }}
        filter={[
          {
            label: common('type'), value: list.filters.type ?? '', options: TYPE_OPTIONS,
            onChange: (value) => list.setFilter('type', value === '' ? undefined : (value as ProductType)),
          },
          {
            label: t('stock'), value: list.filters.stockStatus ?? '', options: STOCK_OPTIONS,
            onChange: (value) => list.setFilter('stockStatus', value === '' ? undefined : (value as StockStatus)),
          },
          ...(canSeeCosts ? [{
            label: t('cost'), value: list.filters.withoutCost ?? '', options: COST_OPTIONS,
            onChange: (value: string) => list.setFilter('withoutCost', value === '' ? undefined : 'true'),
          }] : []),
        ]}
        note={featureFlags.mockProducts && t('demoData')}
        columns={canSeeCosts ? COLUMNS : COLUMNS_WITHOUT_COST}
        rowKey={(p) => p.id}
        actions={(p) => (
          <ListRowActions>
            <LinkButton to={`/products/${p.id}`} state={from}>{common('viewRecord')}</LinkButton>
            {canUpdate && <LinkButton to={`/products/${p.id}/edit`} state={from}>{common('edit')}</LinkButton>}
          </ListRowActions>
        )}
        data={data}
        loading={isFetching}
        errorMessage={error ? getErrorMessage(error, { 404: NOT_AVAILABLE }) : null}
        onRetry={() => void refetch()}
        onPageChange={list.setPage}
        emptyText={t('noItems')}
        noResultsText={common('nothingFound')}
        filtered={list.hasFilters}
      />
    </>
  )
}

/** Indicators for the whole company, without filters. A failure does not prevent using the list: they stay at "—". */
function Summary({ companyId }: { companyId: number }) {
  const { data } = useGetProductsSummaryQuery(companyId)
  return (
    <Indicators items={[
      { label: t('totalItems'), value: data?.total },
      { label: t('physicalProducts'), value: data?.products },
      { label: t('services'), value: data?.services },
      { label: t('lowOrOut'), value: data?.lowOrOutOfStock },
    ]} />
  )
}
