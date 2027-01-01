import { useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { RecordLink } from '@/components/common/RecordLink'
import { translator } from '@/shared/i18n'
import { Alert, BackLink, Badge, Button, DataTable, PageHeader, type Column } from '@/components/ui'
import type { Warehouse } from '@/types/warehouses'
import { useWarehouses, warehouseName } from '@/hooks/warehouses/useWarehouses'
import { WarehouseModal } from '@/components/inventory/WarehouseModal'

const t = translator('inventory')
const common = translator('common')
const doc = translator('documents')

const COLUMNS: readonly Column<Warehouse>[] = [
  { key: 'code', header: t('code'), render: (warehouse) => warehouse.code },
  { key: 'name', header: t('name'), render: (warehouse) => <RecordLink to={`/inventory/warehouses/${warehouse.id}`}>{warehouseName(warehouse)}</RecordLink> },
  { key: 'address', header: common('address'), render: (warehouse) => warehouse.address ?? '—' },
  {
    key: 'status', header: doc('status'),
    render: (warehouse) => (
      <Badge tone={warehouse.active ? 'success' : 'neutral'}>{warehouse.isDefault ? t('activeMain') : warehouse.active ? t('active') : t('inactive')}</Badge>
    ),
  },
]

export function WarehousesRoute() {
  return <ProductsGuard need="inventory"><WarehousesPage /></ProductsGuard>
}

/** Where the company keeps its goods. There is always one, and one of them is the main one: that of whatever does not say which. */
function WarehousesPage() {
  const companyId = useActiveCompanyId() as number
  const { canAdjustStock } = useProductsAccess()
  const { warehouses, isLoading, error, refetch } = useWarehouses(companyId)
  /** As it was on opening: if someone else changes it, the server gives notice. */
  const [editing, setEditing] = useState<Warehouse | 'NEW' | null>(null)
  const [saved, setSaved] = useState<string | null>(null)
  const openEditor = (warehouse: Warehouse | 'NEW') => { setSaved(null); setEditing(warehouse) }

  return (
    <>
      <BackLink to="/inventory" />
      <PageHeader title={t('warehouses')} description={t('warehousesDescription')}
        actions={canAdjustStock && <Button onClick={() => openEditor('NEW')}>{t('addWarehouse')}</Button>} />
      {saved && <Alert variant="success">{t('warehouseSaved', { name: saved })}</Alert>}
      <DataTable caption={t('warehouses')} columns={COLUMNS} rows={error || isLoading ? undefined : warehouses} rowKey={(warehouse) => warehouse.id} loading={isLoading}
        error={error} onRetry={() => void refetch()}
        actions={canAdjustStock ? (warehouse) => (
          <Button variant="link" onClick={() => openEditor(warehouse)} aria-label={t('editWarehouseNamed', { name: warehouseName(warehouse) })}>{common('edit')}</Button>
        ) : undefined} />
      {editing !== null && (
        <WarehouseModal companyId={companyId} warehouse={editing === 'NEW' ? undefined : editing}
          onClose={() => setEditing(null)} onSaved={(warehouse) => { setEditing(null); setSaved(warehouseName(warehouse)) }} />
      )}
    </>
  )
}
