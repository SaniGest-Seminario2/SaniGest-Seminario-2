import { useState } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useLeaveForm } from '@/hooks/common/useLeaveForm'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DetailList, formStyles as styles, LinkButton, PageHeader, Panel } from '@/components/ui'
import { useCreateProductMutation } from '@/apis/products/productsApi'
import { toCreateProductRequest } from '@/services/products/productMappers'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { DUPLICATE_SKU, PRODUCT_FORM_FIELDS, type ProductFormInput, type ProductFormOutput } from '@/schemas/products'
import {
  PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, TAX_OPTION_LABELS, taxOptionOf, type ProductDetail,
} from '@/types/products'
import { ProductForm } from '@/components/products/ProductForm'
import { ProductsGuard } from '@/components/products/ProductsGuard'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

const FORBIDDEN = t('createForbidden')
const NOT_AVAILABLE = t('createUnavailable')
const UNAVAILABLE = t('unavailable')
// Without its own SKU, repeating the creation does not clash: the server would generate another code and the item would be
// duplicated.
const UNCERTAIN = t('uncertain')

export function NewProductRoute() {
  return <ProductsGuard need="create"><NewProductPage /></ProductsGuard>
}

/** `#editor-articulo` of the mockup (pages/productos.html). The categories have their own screen. */
function NewProductPage() {
  const [created, setCreated] = useState<ProductDetail | null>(null)
  // The `key` remounts the empty form when another item is recorded.
  const [formKey, setFormKey] = useState(0)
  return (
    <>
      <PageHeader nested title={t('title')} />
      {created
        ? <CreatedProduct product={created} onAnother={() => { setCreated(null); setFormKey((key) => key + 1) }} />
        : <NewProductForm key={formKey} onCreated={setCreated} />}
    </>
  )
}

function CreatedProduct({ product, onAnother }: { product: ProductDetail; onAnother: () => void }) {
  const navigate = useNavigate()
  const { canRead } = useProductsAccess()
  const { pathOf, brandNameOf } = useProductCatalog(product.companyId)
  return (
    <Panel as="article" className={styles.panel}>
      <Alert variant="success">{t('created')}</Alert>
      <DetailList items={[
        { label: t('name'), value: product.name },
        { label: 'SKU', value: product.sku },
        { label: t('itemType'), value: PRODUCT_TYPE_LABELS[product.type] },
        { label: common('category'), value: product.categoryId && pathOf(product.categoryId) },
        ...(product.brandId === null ? [] : [{ label: t('brand'), value: brandNameOf(product.brandId) }]),
        { label: t('unitOfMeasure'), value: PRODUCT_UNIT_LABELS[product.unit] },
        ...(product.cost === null ? [] : [{ label: t('cost'), value: formatMoney(product.cost) }]),
        { label: t('priceBeforeTax'), value: formatMoney(product.price) },
        { label: 'ITBIS', value: TAX_OPTION_LABELS[taxOptionOf(product)] },
        { label: t('finalPrice'), value: formatMoney(product.finalPrice) },
        ...(product.currentStock === null ? [] : [{ label: t('stock'), value: formatQuantity(product.currentStock) }]),
        { label: doc('status'), value: PRODUCT_STATUS_LABELS[product.status] },
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={() => navigate('/')}>{common('goHome')}</Button>
        {canRead && <LinkButton to="/products">{t('viewItems')}</LinkButton>}
        <Button onClick={onAnother}>{t('addAnother')}</Button>
      </div>
    </Panel>
  )
}

function NewProductForm({ onCreated }: { onCreated: (product: ProductDetail) => void }) {
  const companyId = useActiveCompanyId() as number
  const leave = useLeaveForm('/products')
  const [createProduct] = useCreateProductMutation()
  const [formError, setFormError] = useState<string | null>(null)

  async function submit(values: ProductFormOutput, setError: UseFormSetError<ProductFormInput>) {
    setFormError(null)
    try {
      onCreated(await createProduct({ companyId, body: toCreateProductRequest(values) }).unwrap())
    } catch (error) {
      if (isUncertainWrite(error)) setFormError(UNCERTAIN)
      else if (isApiError(error) && error.status === 403) setFormError(FORBIDDEN)
      else if (isApiError(error) && error.status === 404) setFormError(NOT_AVAILABLE)
      else if (isApiError(error) && error.status === 409) setError('sku', { type: 'server', message: DUPLICATE_SKU }, { shouldFocus: true })
      else if (isApiError(error) && error.status === 503) setFormError(UNAVAILABLE)
      else setFormError(applyServerErrors(error, setError, PRODUCT_FORM_FIELDS))
    }
  }

  return (
    <ProductForm companyId={companyId} onSubmit={submit} onCancel={leave}
      notice={formError && <Alert variant="error">{formError}</Alert>} />
  )
}
