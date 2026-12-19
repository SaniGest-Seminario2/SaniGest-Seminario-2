import { useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { useRecordEditor } from '@/shared/hooks/useRecordEditor'
import { listPathFrom } from '@/shared/lib/recordNavigation'
import { PageHeader } from '@/shared/ui'
import { useGetProductQuery, useLazyGetProductQuery, useUpdateProductMutation } from './api/productsApi'
import { toProductInput } from './model/mappers'
import { DUPLICATE_SKU, PRODUCT_EDIT_FIELDS, type ProductFormInput, type ProductFormOutput } from './model/schemas'
import type { ProductDetail } from './model/types'
import { ProductForm } from './ProductForm'
import { ProductsGuard } from './ProductsGuard'

const NOT_FOUND = 'Este artículo no existe o ya no está disponible.'

export function EditProductRoute() {
  const { productId = '' } = useParams()
  return <ProductsGuard need="update"><EditProductPage key={productId} id={productId} /></ProductsGuard>
}

function EditProductPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
    // La `key` remonta el formulario al cargar otra versión.
    content = (
      <ProductForm key={editor.record.version} companyId={companyId} product={editor.record}
        onSubmit={editor.submit} onCancel={editor.cancel} notice={editor.notice} />
    )
  } else {
    content = (
      <RecordStatus error={query.isFetching ? undefined : query.error} notFoundText={NOT_FOUND} listPath={listPath}
        onRetry={() => void query.refetch()} />
    )
  }
  return (
    <>
      <PageHeader title="Productos y servicios" description="Administra el catálogo de tu empresa." />
      {content}
    </>
  )
}
