import { skipToken } from '@reduxjs/toolkit/query'
import { useLocation, useParams } from 'react-router'
import { useGetProductQuery, useGetProductsQuery } from '@/apis/products/productsApi'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { VariantsForm } from '@/components/products/VariantsForm'
import { PageHeader } from '@/components/ui'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { VARIANTS_MAX } from '@/services/products/variants'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'

const t = translator('products')

/** The variants are new items and their parent changes: it takes both permissions. */
export function NewVariantsRoute() {
  const { productId = '' } = useParams()
  return (
    <ProductsGuard need="create">
      <ProductsGuard need="update"><NewVariantsPage key={productId} id={productId} /></ProductsGuard>
    </ProductsGuard>
  )
}

function NewVariantsPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const listPath = listPathFrom(useLocation().state, '/products')
  const product = useGetProductQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const variants = useGetProductsQuery(product.data?.hasVariants ? { companyId, parentId: id, size: VARIANTS_MAX } : skipToken, { refetchOnMountOrArgChange: true })
  const error = product.error ?? variants.error
  const loading = product.isFetching || variants.isFetching || (product.data?.hasVariants === true && !variants.data)

  let content
  if (!product.data || error || loading) {
    content = (
      <RecordStatus error={loading && !error ? undefined : error} notFoundText={t('notFound')} listPath={listPath}
        onRetry={() => void (product.error ? product.refetch() : variants.refetch())} />
    )
  } else if (product.data.type !== 'PRODUCT' || product.data.parentId !== null) {
    content = <RecordNotFound text={t('cannotHaveVariants')} listPath={listPath} />
  } else {
    content = <VariantsForm key={product.data.version} product={product.data} existing={variants.data?.items ?? []} from={{ from: listPath }} />
  }
  return (
    <>
      <PageHeader nested title={t('title')} />
      {content}
    </>
  )
}
