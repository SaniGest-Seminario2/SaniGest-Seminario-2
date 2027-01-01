import { useLocation, useParams } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { RecordNotFound, RecordStatus } from '@/components/common/RecordStatus'
import { RecordNotice } from '@/components/common/RecordNotice'
import { useRecordEditor } from '@/hooks/common/useRecordEditor'
import { translator } from '@/shared/i18n'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/components/ui'
import { useGetProductQuery, useLazyGetProductQuery, useUpdateProductMutation } from '@/apis/products/productsApi'
import { toProductInput } from '@/services/products/productMappers'
import { DUPLICATE_SKU, PRODUCT_EDIT_FIELDS, type ProductFormInput, type ProductFormOutput } from '@/schemas/products'
import type { ProductDetail } from '@/types/products'
import { ProductForm } from '@/components/products/ProductForm'
import { ProductsGuard } from '@/components/products/ProductsGuard'

const t = translator('products')

const NOT_FOUND = t('notFound')

export function EditProductRoute() {
  const { productId = '' } = useParams()
  return <ProductsGuard need="update"><EditProductPage key={productId} id={productId} /></ProductsGuard>
}

function EditProductPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/products')
  const query = useGetProductQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  const [fetchProduct] = useLazyGetProductQuery()
  const [updateProduct] = useUpdateProductMutation()
  const editor = useRecordEditor<ProductDetail, ProductFormInput, ProductFormOutput>({
    query,
    fields: PRODUCT_EDIT_FIELDS,
    uniqueField: 'sku',
    duplicateMessage: DUPLICATE_SKU,
    save: (values, version) => updateProduct({ companyId, id, body: { ...toProductInput(values), version } }).unwrap(),
    reload: () => fetchProduct({ companyId, id }).unwrap(),
    detailPath: `/products/${id}`,
    from: { from: listPath },
  })

  let content
  if (editor.isGone) {
    content = <RecordNotFound text={NOT_FOUND} listPath={listPath} />
  } else if (editor.record) {
    // The `key` remounts the form when another version is loaded.
    content = (
      <ProductForm key={editor.record.version} companyId={companyId} product={editor.record}
        onSubmit={editor.submit} onCancel={editor.cancel} notice={editor.notice && <RecordNotice notice={editor.notice} />} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader nested title={t('title')} />
      {content}
    </>
  )
}
