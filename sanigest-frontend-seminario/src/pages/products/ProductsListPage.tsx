import { useLocation } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage } from '@/errors/apiError'
import { Indicators } from '@/components/common/Indicators'
import { ListPanel, ListRowActions } from '@/components/common/ListPanel'
import { featureFlags } from '@/shared/config/env'
import { useListQueryParams } from '@/hooks/common/useListQueryParams'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { LinkButton, PageHeader } from '@/components/ui'
import { useGetProductsQuery, useGetProductsSummaryQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import {
  PRODUCT_TYPE_LABELS, PRODUCT_TYPES, STOCK_STATUS_LABELS, STOCK_STATUSES,
  type ProductType, type StockStatus,
} from '@/types/products'
import { PRODUCT_COLUMNS } from '@/components/products/productColumns'
import { ProductsGuard } from '@/components/products/ProductsGuard'

const t = translator('products')
const common = translator('common')

const NOT_AVAILABLE = t('listUnavailable')

type ProductFilters = { type: ProductType; stockStatus: StockStatus; withoutCost: 'true' }
const FILTERS = { type: PRODUCT_TYPES, stockStatus: STOCK_STATUSES, withoutCost: ['true'] } as const
const COST_OPTIONS = [{ value: '', label: t('anyCost') }, { value: 'true', label: t('withoutCost') }]
const TYPE_OPTIONS = [
  { value: '', label: t('allTypes') }, ...PRODUCT_TYPES.map((value) => ({ value, label: PRODUCT_TYPE_LABELS[value] })),
]
const STOCK_OPTIONS = [
  { value: '', label: t('allStock') }, ...STOCK_STATUSES.map((value) => ({ value, label: STOCK_STATUS_LABELS[value] })),
]

const COLUMNS_WITHOUT_COST = PRODUCT_COLUMNS.filter((column) => column.key !== 'cost')

export function ProductsListRoute() {
  return <ProductsGuard need="read"><ProductsListPage /></ProductsGuard>
}

/** `#listado-articulos` of the mockup (pages/productos.html): indicators and list with the server's filters. */
function ProductsListPage() {
  const companyId = useActiveCompanyId() as number
  const { canCreate, canUpdate, canSeeCosts, canAdjustStock } = useProductsAccess()
  const location = useLocation()
  const list = useListQueryParams<never, ProductFilters>({ filters: FILTERS })
  const { data, error, isFetching, refetch } = useGetProductsQuery({
    companyId, page: list.page, size: TABLE_PAGE_SIZE, q: list.q || undefined, type: list.filters.type, stockStatus: list.filters.stockStatus,
    variants: 'GROUPED', withoutCost: canSeeCosts && list.filters.withoutCost === 'true' ? true : undefined,
  })
  // Creation, record and edit carry it so as to return to the list with the same filters.
  const from: FromList = { from: location.pathname + location.search }

  return (
    <>
      <PageHeader title={t('title')} description={t('listDescription')}
        actions={(
          <>
            <LinkButton to="/products/categories">{t('categoriesAndBrands')}</LinkButton>
            <LinkButton to="/products/price-lists">{t('priceLists')}</LinkButton>
            {canAdjustStock && <LinkButton to="/products/count">{t('stockCount')}</LinkButton>}
            {canCreate && <LinkButton to="/products/import" state={from}>{common('importExcel')}</LinkButton>}
            {canCreate && <LinkButton variant="primary" to="/products/new" state={from}>{t('addNew')}</LinkButton>}
          </>
        )} />
      <ProductsSummary companyId={companyId} />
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
        columns={canSeeCosts ? PRODUCT_COLUMNS : COLUMNS_WITHOUT_COST}
        rowKey={(product) => product.id}
        actions={(product) => (
          <ListRowActions>
            <LinkButton to={`/products/${product.id}`} state={from}>{common('viewRecord')}</LinkButton>
            {canUpdate && <LinkButton to={`/products/${product.id}/edit`} state={from}>{common('edit')}</LinkButton>}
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
function ProductsSummary({ companyId }: { companyId: number }) {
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
