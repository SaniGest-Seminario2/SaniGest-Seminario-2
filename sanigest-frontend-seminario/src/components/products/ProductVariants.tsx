import { useGetProductsQuery } from '@/apis/products/productsApi'
import { DataTable, LinkButton } from '@/components/ui'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { VARIANTS_MAX } from '@/services/products/variants'
import { translator } from '@/shared/i18n'
import type { FromList } from '@/shared/lib/recordNavigation'
import { PRODUCT_COLUMNS } from './productColumns'

const t = translator('products')
const COLUMNS = PRODUCT_COLUMNS.filter(({ key }) => ['sku', 'name', 'price', 'currentStock', 'status'].includes(key))

/** The variants of an item, each one with its record. */
export function ProductVariants({ companyId, parentId, from }: { companyId: number; parentId: string; from: FromList }) {
  const { canCreate, canUpdate } = useProductsAccess()
  const { data, error, isFetching, refetch } = useGetProductsQuery({ companyId, parentId, size: VARIANTS_MAX }, { refetchOnMountOrArgChange: true })
  const isFull = (data?.totalElements ?? 0) >= VARIANTS_MAX
  return (
    <>
      <DataTable caption={t('variants')} columns={COLUMNS} rows={data?.items} rowKey={(variant) => variant.id} loading={isFetching} error={error}
        onRetry={() => void refetch()} />
      {canCreate && canUpdate && !isFull && <LinkButton to={`/products/${parentId}/variants/new`} state={from}>{t('addVariants')}</LinkButton>}
    </>
  )
}
