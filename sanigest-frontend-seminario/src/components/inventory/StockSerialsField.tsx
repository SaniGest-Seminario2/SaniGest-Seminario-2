import { skipToken } from '@reduxjs/toolkit/query'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import { LOTS_TO_CHOOSE, useGetStockSerialsQuery } from '@/apis/inventory/inventoryApi'
import { SerialsField, type SerialsFieldProps } from './SerialsField'

const t = translator('inventory')

type Props = Omit<SerialsFieldProps, 'label' | 'options' | 'partial'> & {
  companyId: number
  productId: string
  /** The one the goods leave from. Without it there is only one. */
  warehouseId?: string
  label?: string
  /** Of the box around the field. */
  className?: string
}

/** Serial numbers of the units that leave. It is only shown for the products that have them. */
export function StockSerialsField({ companyId, productId, warehouseId, label = t('serials'), className, ...field }: Props) {
  const { canRead, canSeeHistory } = useProductsAccess()
  const { data: product } = useGetProductQuery(canRead && productId ? { companyId, id: productId } : skipToken)
  const serialized = product?.id === productId && product.tracking === 'SERIAL'
  const { currentData } = useGetStockSerialsQuery(
    serialized && canSeeHistory ? { companyId, productId, warehouseId, status: 'IN_STOCK', size: LOTS_TO_CHOOSE } : skipToken, { refetchOnMountOrArgChange: true })
  if (!serialized && field.value.length === 0 && !field.error) return null
  return (
    <div className={className}>
      <SerialsField {...field} label={label} options={currentData?.items.map((serial) => serial.serial)}
        partial={currentData !== undefined && currentData.totalElements > currentData.items.length} />
    </div>
  )
}
