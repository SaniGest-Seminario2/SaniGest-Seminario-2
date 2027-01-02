import { skipToken } from '@reduxjs/toolkit/query'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { OWN_UNIT_FACTOR, unitLabel } from '@/services/products/units'
import { translator } from '@/shared/i18n'
import { SelectField } from '@/components/ui'
import type { ProductDetail, ProductUnit, UnitConversion } from '@/types/products'

const doc = translator('documents')

type UnitSelectProps = {
  companyId: number
  productId: string
  /** What the line does with the product. */
  use: 'forSale' | 'forPurchase'
  /** Empty: the product's own one. */
  value: string
  /** Of the document, for a unit the product no longer has. */
  factor?: string
  onChange: (unit: string, factor: string, product: ProductDetail) => void
  label?: string
  error?: string
  disabled?: boolean
}

/** Unit of a line. It is only shown for the products that have others besides their own. */
export function UnitSelect({ companyId, productId, use, value, factor, onChange, label = doc('unit'), error, disabled }: UnitSelectProps) {
  const { canRead } = useProductsAccess()
  const { data } = useGetProductQuery(canRead && productId ? { companyId, id: productId } : skipToken)
  const product = data?.id === productId ? data : undefined
  const units: readonly UnitConversion[] = product?.units.filter((other) => other[use]) ?? []
  const isOwn = value === '' || value === product?.unit
  if (units.length === 0 && (isOwn || product === undefined) && !error) return null
  // The one already chosen stays in view even if it can no longer be used: it is changed knowingly.
  const gone = !isOwn && !units.some((other) => other.unit === value)
  return (
    <SelectField label={label} error={error} disabled={disabled || product === undefined} value={isOwn ? '' : value}
      onChange={(event) => {
        const unit = event.target.value
        if (product) onChange(unit, units.find((other) => other.unit === unit)?.factor ?? OWN_UNIT_FACTOR, product)
      }}
      options={[
        ...(product ? [{ value: '', label: unitLabel(product.unit) }] : []),
        ...(gone ? [{ value, label: unitLabel(value as ProductUnit, factor) }] : []),
        ...units.map((other) => ({ value: other.unit, label: unitLabel(other.unit, other.factor) })),
      ]} />
  )
}
