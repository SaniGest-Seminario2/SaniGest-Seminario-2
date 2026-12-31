import { useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useProductsAccess } from '@/features/products/model/productsAccess'
import { ProductsGuard } from '@/features/products/ProductsGuard'
import { RecordLink } from '@/shared/components/RecordLink'
import { translator } from '@/shared/i18n'
import { Alert, BackLink, Badge, Button, DataTable, PageHeader, type Column } from '@/shared/ui'
import type { Warehouse } from './api/inventoryApi'
import { useWarehouses, warehouseName } from './model/useWarehouses'
import { WarehouseModal } from './WarehouseModal'

const t = translator('inventory')
const common = translator('common')
const doc = translator('documents')

const COLUMNS: readonly Column<Warehouse>[] = [
  { key: 'code', header: t('code'), render: (w) => w.code },
  { key: 'name', header: t('name'), render: (w) => <RecordLink to={`/inventory/warehouses/${w.id}`}>{warehouseName(w)}</RecordLink> },
  { key: 'address', header: common('address'), render: (w) => w.address ?? '—' },
  {
    key: 'status', header: doc('status'),
    render: (w) => (
      <Badge tone={w.active ? 'success' : 'neutral'}>{w.isDefault ? t('activeMain') : w.active ? t('active') : t('inactive')}</Badge>
    ),
  },
]

export function WarehousesRoute() {
  return <ProductsGuard need="inventory"><WarehousesPage /></ProductsGuard>
}

/** Where the company keeps its goods. There is always one, and one of them is the main one: that of whatever does not say which. */
function WarehousesPage() {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { canAdjustStock } = useProductsAccess()
  const { warehouses, isLoading, error, refetch } = useWarehouses(companyId)
  /** As it was on opening: if someone else changes it, the server gives notice. */
  const [editing, setEditing] = useState<Warehouse | 'NEW' | null>(null)
  const [saved, setSaved] = useState<string | null>(null)
  const open = (warehouse: Warehouse | 'NEW') => { setSaved(null); setEditing(warehouse) }

  return (
    <>
      <BackLink to="/inventory" />
      <PageHeader title={t('warehouses')} description={t('warehousesDescription')}
        actions={canAdjustStock && <Button onClick={() => open('NEW')}>{t('addWarehouse')}</Button>} />
      {saved && <Alert variant="success">{t('warehouseSaved', { name: saved })}</Alert>}
      <DataTable caption={t('warehouses')} columns={COLUMNS} rows={error || isLoading ? undefined : warehouses} rowKey={(w) => w.id} loading={isLoading}
        error={error} onRetry={() => void refetch()}
        actions={canAdjustStock ? (w) => (
          <Button variant="link" onClick={() => open(w)} aria-label={t('editWarehouseNamed', { name: warehouseName(w) })}>{common('edit')}</Button>
        ) : undefined} />
      {editing !== null && (
        <WarehouseModal companyId={companyId} warehouse={editing === 'NEW' ? undefined : editing}
          onClose={() => setEditing(null)} onSaved={(warehouse) => { setEditing(null); setSaved(warehouseName(warehouse)) }} />
      )}
    </>
  )
}
