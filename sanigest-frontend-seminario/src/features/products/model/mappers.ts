import { normalizeQuantity } from '@/shared/lib/quantity'
import { INVENTORY_DEFAULTS, type ProductFormInput, type ProductFormOutput } from './schemas'
import { EXEMPT, taxOptionOf, taxRateOf, type CreateProductRequest, type ProductDetail, type ProductInput } from './types'

/** Formulario → campos comunes del alta y la edición. No se envía lo vacío ni lo que no aplica al tipo. */
export function toProductInput(values: ProductFormOutput): ProductInput {
  const isProduct = values.type === 'PRODUCT'
  const input: ProductInput = {
    type: values.type,
    name: values.name,
    unit: values.unit,
    cost: values.cost,
    price: values.price,
    taxRate: taxRateOf(values.taxRate),
    trackInventory: isProduct && values.trackInventory,
    status: values.status,
    availableForSale: values.availableForSale,
    availableForPurchase: values.availableForPurchase,
  }
  if (values.taxRate === EXEMPT) input.taxExempt = true
  if (values.sku) input.sku = values.sku
  if (values.category) input.category = values.category
  if (values.description) input.description = values.description
  if (values.mainSupplierId) input.mainSupplierId = values.mainSupplierId
  if (isProduct && values.barcode) input.barcode = values.barcode
  if (input.trackInventory) {
    const minStock = normalizeQuantity(values.minStock)
    const maxStock = normalizeQuantity(values.maxStock)
    if (minStock !== null) input.minStock = minStock
    if (maxStock !== null) input.maxStock = maxStock
    if (values.location) input.location = values.location
  }
  return input
}

/** Cuerpo del `POST`: el único que lleva la existencia inicial. */
export function toCreateProductRequest(values: ProductFormOutput): CreateProductRequest {
  const input = toProductInput(values)
  const initialStock = input.trackInventory ? normalizeQuantity(values.initialStock) : null
  return initialStock === null ? input : { ...input, initialStock }
}

const quantityText = (value: string | null) => (value === null ? '' : normalizeQuantity(value) ?? value)

/** Detalle → valores del formulario. Si no controla existencias, queda el mínimo por defecto por si se activa. */
export function toProductFormValues(product: ProductDetail): ProductFormInput {
  return {
    type: product.type,
    name: product.name,
    sku: product.sku,
    category: product.category ?? '',
    barcode: product.barcode ?? '',
    unit: product.unit,
    description: product.description ?? '',
    // Vacío no pasa la validación: sin ver el costo no se puede guardar uno en 0 por accidente.
    cost: product.cost ?? '',
    price: product.price,
    taxRate: taxOptionOf(product),
    trackInventory: product.trackInventory,
    // No se edita ni se envía: ver `toCreateProductRequest`.
    initialStock: '',
    minStock: product.trackInventory ? quantityText(product.minStock) : INVENTORY_DEFAULTS.minStock,
    maxStock: quantityText(product.maxStock),
    location: product.location ?? '',
    mainSupplierId: product.mainSupplierId ?? '',
    status: product.status,
    availableForSale: product.availableForSale,
    availableForPurchase: product.availableForPurchase,
  }
}
