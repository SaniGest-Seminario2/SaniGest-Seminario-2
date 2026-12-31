import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { Link } from 'react-router'
import { useProductsAccess } from '@/features/access/productsAccess'
import { translator } from '@/shared/i18n'
import { DataTable, Pagination } from '@/shared/ui'
import { useGetStockSerialsQuery } from './api/inventoryApi'
import { warehouseColumn } from './model/columns'
import { purchaseColumn, serialColumn } from './model/serialColumns'
import { useWarehouses } from '@/features/warehouses/model/useWarehouses'

const t = translator('inventory')

/** The serial numbers in stock of a product. */
export function ProductSerials({ companyId, productId, sku }: { companyId: number; productId: string; sku: string }) {
  const { canSeeHistory } = useProductsAccess()
  const { several, nameOf } = useWarehouses(companyId)
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetStockSerialsQuery(
    canSeeHistory ? { companyId, productId, status: 'IN_STOCK', page, size: 20 } : skipToken, { refetchOnMountOrArgChange: true })
  if (!canSeeHistory) return null
  const inWarehouse = warehouseColumn(nameOf)
  return (
    <>
      <DataTable caption={t('serials')} rows={data?.items} rowKey={(s) => s.serial} loading={isFetching} error={error} onRetry={() => void refetch()}
        columns={[serialColumn, ...(several ? [{ ...inWarehouse, render: (s: { warehouseId: string | null }) => (s.warehouseId ? nameOf(s.warehouseId) : t('serialInTransit')) }] : []), purchaseColumn]}
        emptyState={<p>{t('noSerialsOfProduct')}</p>}
        footer={data && data.totalPages > 1 && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
      <p><Link to={`/inventory/serials?q=${encodeURIComponent(sku)}`}>{t('allSerialsOfProduct')}</Link></p>
    </>
  )
}
