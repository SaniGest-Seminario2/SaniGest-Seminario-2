import { useState } from 'react'
import { faBox, faBriefcase } from '@fortawesome/free-solid-svg-icons'
import { skipToken } from '@reduxjs/toolkit/query'
import { Link, useLocation, useParams } from 'react-router'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetSupplierQuery } from '@/features/suppliers/api/suppliersApi'
import { useSuppliersAccess } from '@/features/suppliers/model/suppliersAccess'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { RecordField, RecordTabs } from '@/shared/components/RecordTabs'
import record from '@/shared/components/record.module.css'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, Button, Icon, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { AdjustStockModal } from './AdjustStockModal'
import { useGetProductQuery } from './api/productsApi'
import { formatMargin } from './model/pricing'
import { useProductsAccess } from './model/productsAccess'
import {
  PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, STOCK_STATUS_LABELS, TAX_OPTION_LABELS, taxOptionOf,
  type ProductDetail,
} from './model/types'
import { ProductsGuard } from './ProductsGuard'
import { StockHistory } from './StockHistory'

/** Valores de `?tab=`; el primero es el que se abre por defecto y no aparece en la URL. */
const TABS = [
  { id: 'info', label: 'Información' },
  { id: 'suppliers', label: 'Proveedores' },
  { id: 'inventory', label: 'Inventario' },
  { id: 'history', label: 'Historial' },
] as const
type TabId = (typeof TABS)[number]['id']

export function ProductDetailRoute() {
  const { productId = '' } = useParams()
  return <ProductsGuard need="read"><ProductDetailPage key={productId} id={productId} /></ProductsGuard>
}

/** `#ficha-articulo` de la maqueta. Los importes calculados son los que devuelve el servidor. */
function ProductDetailPage({ id }: { id: string }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/products')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetProductQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title="Productos y servicios" />
      {saved && <Alert variant="success">Cambios guardados</Alert>}
      {data && !error
        ? <ProductCard product={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText="Este artículo no existe o ya no está disponible." />}
    </>
  )
}

function ProductCard({ product, listPath }: { product: ProductDetail; listPath: string }) {
  const { canUpdate, canSeeCosts, canSeeHistory } = useProductsAccess()
  const { canRead: canReadSuppliers } = useSuppliersAccess()
  const isService = product.type === 'SERVICE'
  const visible: Readonly<Record<TabId, boolean>> = {
    info: true, suppliers: canReadSuppliers, inventory: !isService, history: !isService && canSeeHistory,
  }
  const tabs = TABS.filter(({ id }) => visible[id])
  const from: FromList = { from: listPath }
  const category = product.category ? PRODUCT_CATEGORY_LABELS[product.category] : 'Sin categoría'
  return (
    <Panel as="article" className={record.panel}>
      <BackLink to={listPath} />
      <div className={record.header}>
        <div className={record.identity}>
          <span className={record.initials}><Icon icon={isService ? faBriefcase : faBox} /></span>
          <div>
            <h2>{product.name}</h2>
            <p>{product.sku} · {category} · {PRODUCT_STATUS_LABELS[product.status]}</p>
          </div>
        </div>
        <div className={record.actions}>
          {canUpdate && <LinkButton variant="primary" to={`/products/${product.id}/edit`} state={from}>Editar</LinkButton>}
        </div>
      </div>
      <RecordTabs<TabId> label="Ficha del artículo" tabs={tabs}>
        {(tab) => <TabContent tab={tab} product={product} canSeeCosts={canSeeCosts} />}
      </RecordTabs>
    </Panel>
  )
}

const yesNo = (value: boolean) => (value ? 'Sí' : 'No')
const quantity = (value: string | null) => value && formatQuantity(value)

function Field({ label, value }: { label: string; value: string | null }) {
  return <RecordField label={label} value={value} empty="—" />
}

function TabContent({ tab, product: p, canSeeCosts }: { tab: TabId; product: ProductDetail; canSeeCosts: boolean }) {
  switch (tab) {
    case 'suppliers':
      return <MainSupplier product={p} />
    case 'inventory':
      if (!p.trackInventory) return <p>Este artículo no controla existencias.</p>
      return (
        <>
          <StockAdjustment product={p} />
          <Field label="Existencias" value={quantity(p.currentStock)} />
          <Field label="Stock mínimo" value={quantity(p.minStock)} />
          <Field label="Stock máximo" value={quantity(p.maxStock)} />
          <Field label="Estado de stock" value={p.stockStatus && STOCK_STATUS_LABELS[p.stockStatus]} />
          <Field label="Ubicación" value={p.location} />
          {canSeeCosts && <Field label="Valor estimado" value={p.stockValue && formatMoney(p.stockValue)} />}
        </>
      )
    case 'history':
      return <div className={record.wide}><StockHistory companyId={p.companyId} id={p.id} /></div>
    case 'info':
      return (
        <>
          <Field label="Tipo" value={PRODUCT_TYPE_LABELS[p.type]} />
          {canSeeCosts && <Field label="Costo" value={p.cost && formatMoney(p.cost)} />}
          <Field label="Precio sin ITBIS" value={formatMoney(p.price)} />
          <Field label="ITBIS" value={TAX_OPTION_LABELS[taxOptionOf(p)]} />
          <Field label="Precio final" value={formatMoney(p.finalPrice)} />
          {canSeeCosts && <Field label="Beneficio bruto" value={p.grossProfit && formatMoney(p.grossProfit)} />}
          {canSeeCosts && <Field label="Margen bruto" value={formatMargin(p.grossMargin)} />}
          <Field label="Unidad" value={PRODUCT_UNIT_LABELS[p.unit]} />
          <Field label="Código de barras" value={p.barcode} />
          <Field label="Descripción" value={p.description} />
          <Field label="Disponible para ventas" value={yesNo(p.availableForSale)} />
          <Field label="Disponible para compras" value={yesNo(p.availableForPurchase)} />
        </>
      )
  }
}

/** "Ajustar existencias", para quien tiene `INVENTORY_MANAGE`. */
function StockAdjustment({ product }: { product: ProductDetail }) {
  const { canAdjustStock } = useProductsAccess()
  const [open, setOpen] = useState(false)
  const [adjusted, setAdjusted] = useState<string | null>(null)
  if (!canAdjustStock) return null
  return (
    <div className={record.wide}>
      {adjusted && <Alert variant="success">Ajuste {adjusted} registrado</Alert>}
      <Button variant="secondary" onClick={() => setOpen(true)}>Ajustar existencias</Button>
      <AdjustStockModal open={open} product={product} onClose={() => setOpen(false)} onAdjusted={setAdjusted} />
    </div>
  )
}

/** El nombre lo da la API de productos; si no lo trae (el mock no conoce los proveedores), se pide a la de proveedores. */
function MainSupplier({ product }: { product: ProductDetail }) {
  const { canRead } = useSuppliersAccess()
  const { companyId, mainSupplierId: id, mainSupplierName } = product
  const query = useGetSupplierQuery(canRead && id !== null && mainSupplierName === null ? { companyId, id } : skipToken)
  if (id === null) return <p>Sin proveedor asignado.</p>
  const name = mainSupplierName ?? query.data?.name ?? (query.isLoading ? 'Cargando…' : 'Nombre no disponible')
  return <RecordField label="Proveedor principal" value={canRead ? <Link to={`/suppliers/${id}`}>{name}</Link> : name} />
}
