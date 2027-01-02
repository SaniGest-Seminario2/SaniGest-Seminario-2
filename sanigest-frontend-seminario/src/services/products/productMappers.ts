import { normalizeQuantity } from '@/shared/lib/quantity'
import { INVENTORY_DEFAULTS, type ProductFormInput, type ProductFormOutput } from '@/schemas/products'
import { EXEMPT, taxOptionOf, taxRateOf, type CreateProductRequest, type ProductDetail, type ProductInput } from '@/types/products'

/** Form → fields common to creation and edit. What is empty or does not apply to the type is not sent. */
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
  if (values.categoryId) input.categoryId = values.categoryId
  if (values.brandId) input.brandId = values.brandId
  if (values.description) input.description = values.description
  if (values.mainSupplierId) input.mainSupplierId = values.mainSupplierId
  if (isProduct && values.barcode) input.barcode = values.barcode
  if (isProduct && values.units.length > 0) {
    input.units = values.units.map(({ barcode, factor, ...unit }) => ({ ...unit, factor: normalizeQuantity(factor) ?? factor, ...(barcode && { barcode }) }))
  }
  if (input.trackInventory) {
    input.tracking = values.tracking
    if (values.tracking === 'SERIAL' && values.warrantyMonths) input.warrantyMonths = Number(values.warrantyMonths)
    const minStock = normalizeQuantity(values.minStock)
    const maxStock = normalizeQuantity(values.maxStock)
    if (minStock !== null) input.minStock = minStock
    if (maxStock !== null) input.maxStock = maxStock
    if (values.location) input.location = values.location
  }
  return input
}

/** Body of the `POST`: the only one that carries the initial stock. By lot or serial number it enters with a purchase or a count, which say them. */
export function toCreateProductRequest(values: ProductFormOutput): CreateProductRequest {
  const input = toProductInput(values)
  const initialStock = input.trackInventory && values.tracking === 'NONE' ? normalizeQuantity(values.initialStock) : null
  return initialStock === null ? input : { ...input, initialStock, ...(values.warehouseId && { warehouseId: values.warehouseId }) }
}

const quantityText = (value: string | null) => (value === null ? '' : normalizeQuantity(value) ?? value)

/** Detail → form values. If it does not track stock, the default minimum stays in case it is activated. */
export function toProductFormValues(product: ProductDetail): ProductFormInput {
  return {
    type: product.type,
    name: product.name,
    sku: product.sku,
    categoryId: product.categoryId ?? '',
    brandId: product.brandId ?? '',
    barcode: product.barcode ?? '',
    unit: product.unit,
    units: product.units.map((other) => ({ ...other, barcode: other.barcode ?? '' })),
    description: product.description ?? '',
    // Empty does not pass the validation: without seeing the cost, one of 0 cannot be saved by accident.
    cost: product.cost ?? '',
    price: product.price,
    taxRate: taxOptionOf(product),
    trackInventory: product.trackInventory,
    tracking: product.tracking,
    warrantyMonths: product.warrantyMonths === null ? '' : String(product.warrantyMonths),
    // It is neither edited nor sent: see `toCreateProductRequest`.
    initialStock: '',
    warehouseId: '',
    minStock: product.trackInventory ? quantityText(product.minStock) : INVENTORY_DEFAULTS.minStock,
    maxStock: quantityText(product.maxStock),
    location: product.location ?? '',
    mainSupplierId: product.mainSupplierId ?? '',
    status: product.status,
    availableForSale: product.availableForSale,
    availableForPurchase: product.availableForPurchase,
  }
}
