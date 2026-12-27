import { useState } from 'react'
import type { UseFormSetError } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useLeaveForm } from '@/shared/hooks/useLeaveForm'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Alert, Button, DetailList, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { useCreateProductMutation } from './api/productsApi'
import { toCreateProductRequest } from './model/mappers'
import { useProductsAccess } from './model/productsAccess'
import { DUPLICATE_SKU, PRODUCT_FORM_FIELDS, type ProductFormInput, type ProductFormOutput } from './model/schemas'
import {
  PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, TAX_OPTION_LABELS, taxOptionOf, type ProductDetail,
} from './model/types'
import { ProductForm } from './ProductForm'
import { ProductsGuard } from './ProductsGuard'
import styles from './ProductForm.module.css'

const FORBIDDEN = 'No tienes permiso para registrar artículos en esta empresa.'
const NOT_AVAILABLE = 'El registro de artículos no está disponible en este momento.'
const UNAVAILABLE = 'El servicio de productos no está disponible. Inténtalo en unos minutos.'
// Sin SKU propio, repetir el alta no choca: el servidor generaría otro código y el artículo quedaría duplicado.
const UNCERTAIN = 'No pudimos confirmar si el artículo se registró. Antes de intentarlo otra vez, verifica en el listado que '
  + 'no exista; si lo repites y ya se guardó, puede quedar duplicado.'

export function NewProductRoute() {
  return <ProductsGuard need="create"><NewProductPage /></ProductsGuard>
}

/** `#editor-articulo` de la maqueta (pages/productos.html), sin la administración de categorías. */
function NewProductPage() {
  const [created, setCreated] = useState<ProductDetail | null>(null)
  // La `key` remonta el formulario vacío al registrar otro artículo.
  const [formKey, setFormKey] = useState(0)
  return (
    <>
      <PageHeader title="Productos y servicios" description="Administra el catálogo de tu empresa." />
      {created
        ? <CreatedProduct product={created} onAnother={() => { setCreated(null); setFormKey((k) => k + 1) }} />
        : <NewProductForm key={formKey} onCreated={setCreated} />}
    </>
  )
}

function CreatedProduct({ product, onAnother }: { product: ProductDetail; onAnother: () => void }) {
  const navigate = useNavigate()
  const { canRead } = useProductsAccess()
  return (
    <Panel as="article" className={styles.panel}>
      <Alert variant="success">Artículo registrado correctamente</Alert>
      <DetailList items={[
        { label: 'Nombre', value: product.name },
        { label: 'SKU', value: product.sku },
        { label: 'Tipo de artículo', value: PRODUCT_TYPE_LABELS[product.type] },
        { label: 'Categoría', value: product.category ? PRODUCT_CATEGORY_LABELS[product.category] : null },
        { label: 'Unidad de medida', value: PRODUCT_UNIT_LABELS[product.unit] },
        ...(product.cost === null ? [] : [{ label: 'Costo', value: formatMoney(product.cost) }]),
        { label: 'Precio sin ITBIS', value: formatMoney(product.price) },
        { label: 'ITBIS', value: TAX_OPTION_LABELS[taxOptionOf(product)] },
        { label: 'Precio final', value: formatMoney(product.finalPrice) },
        ...(product.currentStock === null ? [] : [{ label: 'Existencias', value: formatQuantity(product.currentStock) }]),
        { label: 'Estado', value: PRODUCT_STATUS_LABELS[product.status] },
      ]} />
      <div className={styles.actions}>
        <Button variant="secondary" onClick={() => navigate('/')}>Ir al inicio</Button>
        {canRead && <LinkButton to="/products">Ver artículos</LinkButton>}
        <Button onClick={onAnother}>Registrar otro artículo</Button>
      </div>
    </Panel>
  )
}

function NewProductForm({ onCreated }: { onCreated: (product: ProductDetail) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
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
