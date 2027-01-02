import { skipToken } from '@reduxjs/toolkit/query'
import { useEffect } from 'react'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { addQuantities } from '@/shared/lib/quantity'
import { useGetStockLevelsQuery } from '@/apis/inventory/inventoryApi'

type Props = {
  companyId: number
  id: string
  /** Without it, what counts is the total: there is only one warehouse, or the document does not say which. */
  warehouseId?: string
  /** `stock`: `null` if the item does not track it. `cost`: `null` if the person cannot see it. */
  onStock: (id: string, stock: string | null, price: string, cost: string | null) => void
}

/** Reads the stock, the price and the cost of a product on sale and communicates them. In a warehouse, or by lot, what is set aside or expired does not count. */
export function StockReader({ companyId, id, warehouseId, onStock }: Props) {
  const { canRead } = useProductsAccess()
  const { data } = useGetProductQuery(canRead ? { companyId, id } : skipToken)
  const tracked = data?.type === 'PRODUCT' && data.currentStock !== null
  const byLot = data?.tracking === 'LOT'
  const { currentData: levels } = useGetStockLevelsQuery(
    tracked && (warehouseId || byLot) ? { companyId, warehouseId, productId: id, size: 100 } : skipToken, { refetchOnMountOrArgChange: true })
  // `undefined`: not known yet.
  const stock = data === undefined ? undefined : !tracked ? null
    : !warehouseId && !byLot ? data.currentStock : levels && addQuantities('0', ...levels.items.map((level) => level.available))
  const price = data?.price
  const cost = data?.cost ?? null
  useEffect(() => {
    if (stock !== undefined && price !== undefined) onStock(id, stock, price, cost)
  }, [stock, price, cost, id, onStock])
  return null
}
