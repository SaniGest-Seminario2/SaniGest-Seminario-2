import { skipToken } from '@reduxjs/toolkit/query'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import { DataTable } from '@/components/ui'
import { useGetStockLevelsQuery } from '@/apis/inventory/inventoryApi'
import { quantityColumns, warehouseColumn } from './stockColumns'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'

const t = translator('inventory')

/** What there is of a product in each warehouse. With a single one it would repeat the total: it is not shown. */
export function StockByWarehouse({ companyId, productId }: { companyId: number; productId: string }) {
  const { canSeeHistory } = useProductsAccess()
  const { several, nameOf } = useWarehouses(companyId)
  const { data, error, isFetching, refetch } = useGetStockLevelsQuery(
    several && canSeeHistory ? { companyId, productId, allProducts: true, size: 100 } : skipToken, { refetchOnMountOrArgChange: true })
  if (!several) return null
  return (
    <DataTable caption={t('stockByWarehouse')} columns={[warehouseColumn(nameOf), ...quantityColumns(data?.items)]} rows={data?.items} rowKey={(level) => level.warehouseId}
      loading={isFetching} error={error} onRetry={() => void refetch()} />
  )
}
