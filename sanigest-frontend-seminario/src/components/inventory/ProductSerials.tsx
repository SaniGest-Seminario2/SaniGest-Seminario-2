import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { Link } from 'react-router'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import { DataTable, Pagination } from '@/components/ui'
import { useGetStockSerialsQuery } from '@/apis/inventory/inventoryApi'
import { warehouseColumn } from './stockColumns'
import { purchaseColumn, serialColumn } from './serialColumns'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'

const t = translator('inventory')

/** The serial numbers in stock of a product. */
export function ProductSerials({ companyId, productId, sku }: { companyId: number; productId: string; sku: string }) {
  const { canSeeHistory } = useProductsAccess()
  const { several, nameOf } = useWarehouses(companyId)
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetStockSerialsQuery(
    canSeeHistory ? { companyId, productId, status: 'IN_STOCK', page, size: TABLE_PAGE_SIZE } : skipToken, { refetchOnMountOrArgChange: true })
  if (!canSeeHistory) return null
  const inWarehouse = warehouseColumn(nameOf)
  return (
    <>
      <DataTable caption={t('serials')} rows={data?.items} rowKey={(serial) => serial.serial} loading={isFetching} error={error} onRetry={() => void refetch()}
        columns={[serialColumn, ...(several ? [{ ...inWarehouse, render: (level: { warehouseId: string | null }) => (level.warehouseId ? nameOf(level.warehouseId) : t('serialInTransit')) }] : []), purchaseColumn]}
        emptyState={<p>{t('noSerialsOfProduct')}</p>}
        footer={data && data.totalPages > 1 && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
      <p><Link to={`/inventory/serials?q=${encodeURIComponent(sku)}`}>{t('allSerialsOfProduct')}</Link></p>
    </>
  )
}
