import { skipToken } from '@reduxjs/toolkit/query'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { SelectField } from '@/components/ui'
import { LOTS_TO_CHOOSE, useGetStockLotsQuery } from '@/apis/inventory/inventoryApi'
import { lotWithDate } from '@/services/inventory/lots'

const t = translator('inventory')
const doc = translator('documents')

type Props = {
  companyId: number
  productId: string
  /** The one the goods leave from. Without it there is only one. */
  warehouseId?: string
  /** Empty: the server takes what expires first. */
  value: string
  onChange: (lot: string) => void
  label?: string
  error?: string
  disabled?: boolean
  /** Of the box around the field. */
  className?: string
}

/** Lot the units of a line leave from. It is only shown for the products controlled by lot. */
export function LotSelect({ companyId, productId, warehouseId, value, onChange, label = doc('lot'), error, disabled, className }: Props) {
  const { canRead, canSeeHistory } = useProductsAccess()
  const { data: product } = useGetProductQuery(canRead && productId ? { companyId, id: productId } : skipToken)
  const byLot = product?.id === productId && product.tracking === 'LOT'
  const { currentData } = useGetStockLotsQuery(
    byLot && canSeeHistory ? { companyId, productId, warehouseId, size: LOTS_TO_CHOOSE } : skipToken, { refetchOnMountOrArgChange: true })
  if (!byLot && !value && !error) return null
  const usable = (currentData?.items ?? []).filter((lot) => lot.lot !== null && !lot.expired && lot.available !== '0')
  // The one already chosen stays in view even if it can no longer be used: it is changed knowingly.
  const gone = value !== '' && !usable.some((lot) => lot.lot === value)
  return (
    <div className={className}>
      <SelectField label={label} error={error} disabled={disabled} value={value} onChange={(event) => onChange(event.target.value)}
        options={[
          { value: '', label: t('firstToExpire') },
          ...(gone ? [{ value, label: currentData ? t('lotUnavailable', { lot: value }) : value }] : []),
          ...usable.map((lot) => ({ value: lot.lot as string, label: t('lotOption', { lot: lotWithDate(lot), quantity: formatQuantity(lot.available) }) })),
        ]} />
    </div>
  )
}
