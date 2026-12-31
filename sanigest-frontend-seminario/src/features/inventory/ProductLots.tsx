import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useProductsAccess } from '@/features/access/productsAccess'
import { useDocumentDefaults } from '@/features/company-settings/model/useDocumentDefaults'
import { translator } from '@/shared/i18n'
import { DataTable, Pagination } from '@/shared/ui'
import { useGetStockLotsQuery } from './api/inventoryApi'
import { warehouseColumn } from './model/columns'
import { lotColumn, lotStockColumns } from './model/lotColumns'
import { useWarehouses } from '@/features/warehouses/model/useWarehouses'

const t = translator('inventory')

/** The lots with stock of a product. */
export function ProductLots({ companyId, productId }: { companyId: number; productId: string }) {
  const { canSeeHistory } = useProductsAccess()
  const { several, nameOf } = useWarehouses(companyId)
  const { expiryAlertDays } = useDocumentDefaults(companyId)
  const [page, setPage] = useState(0)
  const { data, error, isFetching, refetch } = useGetStockLotsQuery(
    canSeeHistory ? { companyId, productId, page, size: 20 } : skipToken, { refetchOnMountOrArgChange: true })
  if (!canSeeHistory) return null
  return (
    <DataTable caption={t('lots')} columns={[lotColumn, ...(several ? [warehouseColumn(nameOf)] : []), ...lotStockColumns(expiryAlertDays)]} rows={data?.items}
      rowKey={(l) => `${l.warehouseId}:${l.lot ?? ''}`} loading={isFetching} error={error} onRetry={() => void refetch()}
      emptyState={<p>{t('noLotsOfProduct')}</p>}
      footer={data && data.totalPages > 1 && <Pagination page={data} onPageChange={setPage} disabled={isFetching} />} />
  )
}
