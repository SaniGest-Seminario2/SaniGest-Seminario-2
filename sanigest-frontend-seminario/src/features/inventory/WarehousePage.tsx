import { useParams } from 'react-router'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { useProductsAccess } from '@/features/access/productsAccess'
import { ProductsGuard } from '@/features/products/ProductsGuard'
import { usePurchasesAccess } from '@/features/access/purchasesAccess'
import { RecordNotFound, RecordStatus } from '@/shared/components/RecordStatus'
import { translator } from '@/shared/i18n'
import { Alert, BackLink, LinkButton, PageHeader } from '@/shared/ui'
import { useWarehouses, warehouseName } from '@/features/warehouses/model/useWarehouses'
import { StockLevelsList } from './StockLevelsPage'

const t = translator('inventory')
const LIST = '/inventory/warehouses'

export function WarehouseRoute() {
  return <ProductsGuard need="inventory"><WarehousePage /></ProductsGuard>
}

/** What a warehouse has, and the ways of putting goods in it: a purchase, a transfer or a count. */
function WarehousePage() {
  const id = useParams().warehouseId
  const companyId = useActiveCompanyId() as number
  const { canAdjustStock } = useProductsAccess()
  const canBuy = usePurchasesAccess().creatableTypes.includes('PURCHASE')
  const { warehouses, several, isLoading, error, refetch } = useWarehouses(companyId)
  const warehouse = warehouses.find((w) => w.id === id)
  if (!warehouse) {
    return (
      <>
        <PageHeader title={t('warehouses')} />
        {isLoading || error
          ? <RecordStatus error={error} listPath={LIST} onRetry={() => void refetch()} notFoundText={t('warehouseNotFound')} />
          : <RecordNotFound text={t('warehouseNotFound')} listPath={LIST} />}
      </>
    )
  }
  return (
    <>
      <BackLink to={LIST} />
      <PageHeader title={warehouseName(warehouse)} description={[warehouse.code, warehouse.address].filter(Boolean).join(' · ')}
        actions={warehouse.active && (
          <>
            {canBuy && <LinkButton to={`/purchases/new?warehouse=${warehouse.id}`}>{t('receivePurchase')}</LinkButton>}
            {canAdjustStock && several && <LinkButton to={`/inventory/transfers/new?to=${warehouse.id}`}>{t('transferHere')}</LinkButton>}
            {canAdjustStock && <LinkButton to={`/products/count?warehouse=${warehouse.id}`}>{t('countStock')}</LinkButton>}
          </>
        )} />
      {!warehouse.active && <Alert variant="info">{t('inactiveNotice')}</Alert>}
      <StockLevelsList warehouse={warehouse} />
    </>
  )
}
