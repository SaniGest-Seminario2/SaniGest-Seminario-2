import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { TABLE_PAGE_SIZE } from '@/constants/pagination'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useDocumentDefaults } from '@/hooks/company-settings/useDocumentDefaults'
import { translator } from '@/shared/i18n'
import { DataTable, Pagination } from '@/components/ui'
import { useGetStockLotsQuery } from '@/apis/inventory/inventoryApi'
import { warehouseColumn } from './stockColumns'
import { lotColumn, lotStockColumns } from './lotColumns'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'

const t = translator('inventory')

/** The lots with stock of a product. */
export function ProductLots({ companyId, productId }: { companyId: number; productId: string }) {
  const { canSeeHistory } = useProductsAccess()
  const { several, nameOf } = useWarehouses(companyId)
  const { expiryAlertDays } = useDocumentDefaults(companyId)
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetStockLotsQuery(
    canSeeHistory ? { companyId, productId, page, size: TABLE_PAGE_SIZE } : skipToken, { refetchOnMountOrArgChange: true })
  if (!canSeeHistory) return null
  return (
    <DataTable caption={t('lots')} columns={[lotColumn, ...(several ? [warehouseColumn(nameOf)] : []), ...lotStockColumns(expiryAlertDays)]} rows={data?.items}
      rowKey={(lot) => `${lot.warehouseId}:${lot.lot ?? ''}`} loading={isFetching} error={error} onRetry={() => void refetch()}
      emptyState={<p>{t('noLotsOfProduct')}</p>}
      footer={data && data.totalPages > 1 && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
