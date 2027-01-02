import { useGetPriceListsQuery } from '@/apis/products/priceListsApi'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { Alert, BackLink, Badge, DataTable, LinkButton, PageHeader, type Column } from '@/components/ui'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { describeValidity } from '@/services/products/priceLists'
import { language, translator } from '@/shared/i18n'
import { CATEGORY_LABELS } from '@/types/customers'
import type { PriceListSummary } from '@/types/priceLists'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

function customersOf({ customerCategories, customerCount }: PriceListSummary): string {
  const names = [...customerCategories.map((category) => CATEGORY_LABELS[category]), ...(customerCount > 0 ? [t('assignedCount', { count: customerCount })] : [])]
  return names.length > 0 ? new Intl.ListFormat(language).format(names) : t('nobody')
}

const COLUMNS: readonly Column<PriceListSummary>[] = [
  { key: 'name', header: t('name'), render: (list) => list.name },
  { key: 'customers', header: t('customersWithList'), render: customersOf },
  { key: 'validity', header: t('validity'), render: describeValidity },
  { key: 'items', header: t('prices'), align: 'end', render: (list) => list.itemCount },
  {
    key: 'status', header: doc('status'),
    render: ({ active }) => <Badge tone={active ? 'success' : 'neutral'}>{active ? t('categoryActive') : t('categoryInactive')}</Badge>,
  },
]

export function PriceListsRoute() {
  return <ProductsGuard need="read"><PriceListsPage /></ProductsGuard>
}

/** Prices other than the catalog's, for some customers. */
function PriceListsPage() {
  const companyId = useActiveCompanyId() as number
  const { canUpdate } = useProductsAccess()
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetPriceListsQuery({ companyId }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <BackLink to="/products" />
      <PageHeader title={t('priceLists')} description={t('priceListsDescription')}
        actions={canUpdate && <LinkButton variant="primary" to="/products/price-lists/new">{t('addPriceList')}</LinkButton>} />
      {saved && <Alert variant="success">{common('changesSaved')}</Alert>}
      <DataTable caption={t('priceLists')} columns={COLUMNS} rows={data} rowKey={(list) => list.id} loading={isFetching} error={error}
        onRetry={() => void refetch()} emptyState={<p>{t('noPriceLists')}</p>}
        actions={(list) => <LinkButton to={`/products/price-lists/${list.id}`}>{canUpdate ? common('edit') : common('viewRecord')}</LinkButton>} />
    </>
  )
}
