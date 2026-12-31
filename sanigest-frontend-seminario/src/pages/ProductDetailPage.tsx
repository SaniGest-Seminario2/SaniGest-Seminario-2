import { useState } from 'react'
import { faBox, faBriefcase } from '@fortawesome/free-solid-svg-icons'
import { skipToken } from '@reduxjs/toolkit/query'
import { Link, useLocation, useParams } from 'react-router'
import { ProductLots } from '@/features/inventory/ProductLots'
import { ProductSerials } from '@/features/inventory/ProductSerials'
import { StockByWarehouse } from '@/features/inventory/StockByWarehouse'
import { useActiveCompanyId } from '@/features/company/useActiveCompanyId'
import { useGetSupplierQuery } from '@/features/suppliers/api/suppliersApi'
import { useSuppliersAccess } from '@/features/access/suppliersAccess'
import { RecordStatus } from '@/shared/components/RecordStatus'
import { RecordField, RecordTabs } from '@/shared/components/RecordTabs'
import record from '@/shared/components/record.module.css'
import { useSavedNotice } from '@/shared/hooks/useSavedNotice'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, Button, Icon, LinkButton, PageHeader, Panel } from '@/shared/ui'
import { AdjustStockModal } from '@/features/inventory/AdjustStockModal'
import { useGetProductQuery } from '@/features/products/api/productsApi'
import { formatMargin } from '@/features/products/model/pricing'
import { useProductsAccess } from '@/features/access/productsAccess'
import {
  PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, STOCK_STATUS_LABELS, TAX_OPTION_LABELS, taxOptionOf, TRACKING_LABELS,
  type ProductDetail,
} from '@/features/products/model/types'
import { ProductsGuard } from '@/features/products/ProductsGuard'
import { StockHistory } from '@/features/inventory/StockHistory'
import { StockKardex } from '@/features/inventory/StockKardex'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const transfers = translator('transfers')

/** Values of `?tab=`; the first one is the one opened by default and does not appear in the URL. */
const TABS = [
  { id: 'info', label: t('info') },
  { id: 'suppliers', label: t('suppliers') },
  { id: 'inventory', label: t('inventory') },
  { id: 'history', label: t('history') },
  { id: 'kardex', label: t('kardex') },
] as const
type TabId = (typeof TABS)[number]['id']

export function ProductDetailRoute() {
  const { productId = '' } = useParams()
  return <ProductsGuard need="read"><ProductDetailPage key={productId} id={productId} /></ProductsGuard>
}

/** `#ficha-articulo` of the mockup. The calculated amounts are the ones the server returns. */
function ProductDetailPage({ id }: { id: string }) {
  const companyId = useActiveCompanyId() as number
  const { state } = useLocation()
  const listPath = listPathFrom(state, '/products')
  const saved = useSavedNotice()
  const { data, error, isFetching, refetch } = useGetProductQuery({ companyId, id }, { refetchOnMountOrArgChange: true })
  return (
    <>
      <PageHeader nested title={t('title')} />
      {saved && <Alert variant="success">{common('changesSaved')}</Alert>}
      {data && !error
        ? <ProductCard product={data} listPath={listPath} />
        : <RecordStatus error={isFetching ? undefined : error} listPath={listPath} onRetry={() => void refetch()}
            notFoundText={t('notFound')} />}
    </>
  )
}

function ProductCard({ product, listPath }: { product: ProductDetail; listPath: string }) {
  const { canUpdate, canSeeCosts, canSeeHistory } = useProductsAccess()
  const { canRead: canReadSuppliers } = useSuppliersAccess()
  const isService = product.type === 'SERVICE'
  const visible: Readonly<Record<TabId, boolean>> = {
    info: true, suppliers: canReadSuppliers, inventory: !isService, history: !isService && canSeeHistory, kardex: !isService && canSeeHistory,
  }
  const tabs = TABS.filter(({ id }) => visible[id])
  const from: FromList = { from: listPath }
  const category = product.category ? PRODUCT_CATEGORY_LABELS[product.category] : t('noCategory')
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
          {canUpdate && <LinkButton variant="primary" to={`/products/${product.id}/edit`} state={from}>{common('edit')}</LinkButton>}
        </div>
      </div>
      <RecordTabs<TabId> label={t('itemRecord')} tabs={tabs}>
        {(tab) => <TabContent tab={tab} product={product} canSeeCosts={canSeeCosts} />}
      </RecordTabs>
    </Panel>
  )
}

const yesNo = (value: boolean) => (value ? common('yes') : common('no'))
const quantity = (value: string | null) => value && formatQuantity(value)

function Field({ label, value }: { label: string; value: string | null }) {
  return <RecordField label={label} value={value} empty="—" />
}

function TabContent({ tab, product: p, canSeeCosts }: { tab: TabId; product: ProductDetail; canSeeCosts: boolean }) {
  switch (tab) {
    case 'suppliers':
      return <MainSupplier product={p} />
    case 'inventory':
      if (!p.trackInventory) return <p>{t('notTracked')}</p>
      return (
        <>
          <StockAdjustment product={p} />
          <Field label={t('stock')} value={quantity(p.currentStock)} />
          {p.inTransit !== null && p.inTransit !== '0' && <Field label={transfers('inTransit')} value={quantity(p.inTransit)} />}
          <Field label={t('minStock')} value={quantity(p.minStock)} />
          <Field label={t('maxStock')} value={quantity(p.maxStock)} />
          <Field label={t('stockStatus')} value={p.stockStatus && STOCK_STATUS_LABELS[p.stockStatus]} />
          <Field label={t('location')} value={p.location} />
          {p.tracking !== 'NONE' && <Field label={t('tracking')} value={TRACKING_LABELS[p.tracking]} />}
          {p.warrantyMonths !== null && <Field label={t('warrantyMonths')} value={t('warrantyLength', { count: p.warrantyMonths })} />}
          {canSeeCosts && <Field label={t('inventoryValue')} value={p.stockValue && formatMoney(p.stockValue)} />}
          <div className={record.wide}><StockByWarehouse companyId={p.companyId} productId={p.id} /></div>
          {p.tracking === 'LOT' && <div className={record.wide}><ProductLots companyId={p.companyId} productId={p.id} /></div>}
          {p.tracking === 'SERIAL' && <div className={record.wide}><ProductSerials companyId={p.companyId} productId={p.id} sku={p.sku} /></div>}
        </>
      )
    case 'history':
      return <div className={record.wide}><StockHistory companyId={p.companyId} id={p.id} serialized={p.tracking === 'SERIAL'} /></div>
    case 'kardex':
      return <div className={record.wide}><StockKardex product={p} /></div>
    case 'info':
      return (
        <>
          <Field label={common('type')} value={PRODUCT_TYPE_LABELS[p.type]} />
          {canSeeCosts && <Field label={t('cost')} value={p.cost && formatMoney(p.cost)} />}
          <Field label={t('priceBeforeTax')} value={formatMoney(p.price)} />
          <Field label="ITBIS" value={TAX_OPTION_LABELS[taxOptionOf(p)]} />
          <Field label={t('finalPrice')} value={formatMoney(p.finalPrice)} />
          {canSeeCosts && <Field label={t('grossProfit')} value={p.grossProfit && formatMoney(p.grossProfit)} />}
          {canSeeCosts && <Field label={t('grossMargin')} value={formatMargin(p.grossMargin)} />}
          <Field label={doc('unit')} value={PRODUCT_UNIT_LABELS[p.unit]} />
          <Field label={t('barcode')} value={p.barcode} />
          <Field label={common('description')} value={p.description} />
          <Field label={t('forSale')} value={yesNo(p.availableForSale)} />
          <Field label={t('forPurchase')} value={yesNo(p.availableForPurchase)} />
        </>
      )
  }
}

/** "Ajustar existencias", for whoever has `INVENTORY_MANAGE`. */
function StockAdjustment({ product }: { product: ProductDetail }) {
  const { canAdjustStock } = useProductsAccess()
  const [open, setOpen] = useState(false)
  const [adjusted, setAdjusted] = useState<string | null>(null)
  if (!canAdjustStock) return null
  return (
    <div className={record.wide}>
      {adjusted && <Alert variant="success">{t('adjustmentRecorded', { number: adjusted })}</Alert>}
      <Button variant="secondary" onClick={() => setOpen(true)}>{t('adjustStock')}</Button>
      <AdjustStockModal open={open} product={product} onClose={() => setOpen(false)} onAdjusted={setAdjusted} />
    </div>
  )
}

/** The products API gives the name; if it does not carry it (the mock does not know the suppliers), it is requested from the suppliers one. */
function MainSupplier({ product }: { product: ProductDetail }) {
  const { canRead } = useSuppliersAccess()
  const { companyId, mainSupplierId: id, mainSupplierName } = product
  const query = useGetSupplierQuery(canRead && id !== null && mainSupplierName === null ? { companyId, id } : skipToken)
  if (id === null) return <p>{t('noSupplierAssigned')}</p>
  const name = mainSupplierName ?? query.data?.name ?? (query.isLoading ? common('loading') : t('nameNotAvailable'))
  return <RecordField label={t('mainSupplier')} value={canRead ? <Link to={`/suppliers/${id}`}>{name}</Link> : name} />
}
