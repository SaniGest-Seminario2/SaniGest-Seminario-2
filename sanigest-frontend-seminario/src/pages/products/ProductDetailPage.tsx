import { useState } from 'react'
import { faBox, faBriefcase } from '@fortawesome/free-solid-svg-icons'
import { skipToken } from '@reduxjs/toolkit/query'
import { Link, useLocation, useParams } from 'react-router'
import { RecordHistory } from '@/components/audit/RecordHistory'
import { ProductLots } from '@/components/inventory/ProductLots'
import { ProductSerials } from '@/components/inventory/ProductSerials'
import { StockByWarehouse } from '@/components/inventory/StockByWarehouse'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { usePermission } from '@/hooks/company/usePermission'
import { useGetSupplierQuery } from '@/apis/suppliers/suppliersApi'
import { useSuppliersAccess } from '@/hooks/access/suppliersAccess'
import { RecordStatus } from '@/components/common/RecordStatus'
import { RecordField, RecordTabs } from '@/components/common/RecordTabs'
import record from '@/components/common/record.module.css'
import { useSavedNotice } from '@/hooks/common/useSavedNotice'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { listPathFrom, type FromList } from '@/shared/lib/recordNavigation'
import { BackLink, Alert, Button, Icon, LinkButton, PageHeader, Panel } from '@/components/ui'
import { AdjustStockModal } from '@/components/inventory/AdjustStockModal'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { formatMargin } from '@/services/products/pricing'
import { unitLabel } from '@/services/products/units'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import {
  PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, STOCK_STATUS_LABELS, TAX_OPTION_LABELS, taxOptionOf, TRACKING_LABELS,
  type ProductDetail, type UnitConversion,
} from '@/types/products'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { ProductVariants } from '@/components/products/ProductVariants'
import { StockHistory } from '@/components/inventory/StockHistory'
import { StockKardex } from '@/components/inventory/StockKardex'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const transfers = translator('transfers')
const audit = translator('audit')

/** Values of `?tab=`; the first one is the one opened by default and does not appear in the URL. */
const TABS = [
  { id: 'info', label: t('info') },
  { id: 'variants', label: t('variants') },
  { id: 'suppliers', label: t('suppliers') },
  { id: 'inventory', label: t('inventory') },
  { id: 'history', label: t('stockMovements') },
  { id: 'kardex', label: t('kardex') },
  { id: 'audit', label: audit('history') },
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
  const { canCreate, canUpdate, canSeeCosts, canSeeHistory } = useProductsAccess()
  const { canRead: canReadSuppliers } = useSuppliersAccess()
  const canReadAudit = usePermission('AUDIT_READ')
  const isService = product.type === 'SERVICE'
  // A parent has no stock of its own: its variants do.
  const isStocked = !isService && !product.hasVariants
  const visible: Readonly<Record<TabId, boolean>> = {
    info: true, variants: product.hasVariants, suppliers: canReadSuppliers, inventory: isStocked, history: isStocked && canSeeHistory, kardex: isStocked && canSeeHistory,
    audit: canReadAudit,
  }
  const tabs = TABS.filter(({ id }) => visible[id])
  const from: FromList = { from: listPath }
  const { pathOf } = useProductCatalog(product.companyId)
  const category = product.categoryId === null ? t('noCategory') : pathOf(product.categoryId)
  return (
    <Panel as="article" className={record.panel}>
      <BackLink to={listPath} />
      <div className={record.header}>
        <div className={record.identity}>
          <span className={record.initials}><Icon icon={isService ? faBriefcase : faBox} /></span>
          <div>
            <h2>{product.name}</h2>
            <p>{[product.sku, category, PRODUCT_STATUS_LABELS[product.status]].filter(Boolean).join(' · ')}</p>
          </div>
        </div>
        <div className={record.actions}>
          {canCreate && canUpdate && isStocked && product.parentId === null && (
            <LinkButton to={`/products/${product.id}/variants/new`} state={from}>{t('createVariantsAction')}</LinkButton>
          )}
          {canUpdate && <LinkButton variant="primary" to={`/products/${product.id}/edit`} state={from}>{common('edit')}</LinkButton>}
        </div>
      </div>
      <RecordTabs<TabId> label={t('itemRecord')} tabs={tabs}>
        {(tab) => <TabContent tab={tab} product={product} canSeeCosts={canSeeCosts} from={from} />}
      </RecordTabs>
    </Panel>
  )
}

/** What is done with another unit of the item, and its barcode. */
const describeUnit = ({ forSale, forPurchase, barcode }: UnitConversion) =>
  [forSale && t('unitForSale'), forPurchase && t('unitForPurchase'), barcode].filter(Boolean).join(' · ')
const yesNo = (value: boolean) => (value ? common('yes') : common('no'))
const formatOptionalQuantity = (value: string | null) => value && formatQuantity(value)

function ProductDataField({ label, value }: { label: string; value: string | null }) {
  return <RecordField label={label} value={value} empty="—" />
}

function TabContent({ tab, product, canSeeCosts, from }: { tab: TabId; product: ProductDetail; canSeeCosts: boolean; from: FromList }) {
  switch (tab) {
    case 'variants':
      return <div className={record.wide}><ProductVariants companyId={product.companyId} parentId={product.id} from={from} /></div>
    case 'suppliers':
      return <MainSupplier product={product} />
    case 'inventory':
      if (!product.trackInventory) return <p>{t('notTracked')}</p>
      return (
        <>
          <StockAdjustment product={product} />
          <ProductDataField label={t('stock')} value={formatOptionalQuantity(product.currentStock)} />
          {product.inTransit !== null && product.inTransit !== '0' && <ProductDataField label={transfers('inTransit')} value={formatOptionalQuantity(product.inTransit)} />}
          <ProductDataField label={t('minStock')} value={formatOptionalQuantity(product.minStock)} />
          <ProductDataField label={t('maxStock')} value={formatOptionalQuantity(product.maxStock)} />
          <ProductDataField label={t('stockStatus')} value={product.stockStatus && STOCK_STATUS_LABELS[product.stockStatus]} />
          <ProductDataField label={t('location')} value={product.location} />
          {product.tracking !== 'NONE' && <ProductDataField label={t('tracking')} value={TRACKING_LABELS[product.tracking]} />}
          {product.warrantyMonths !== null && <ProductDataField label={t('warrantyMonths')} value={t('warrantyLength', { count: product.warrantyMonths })} />}
          {canSeeCosts && <ProductDataField label={t('inventoryValue')} value={product.stockValue && formatMoney(product.stockValue)} />}
          <div className={record.wide}><StockByWarehouse companyId={product.companyId} productId={product.id} /></div>
          {product.tracking === 'LOT' && <div className={record.wide}><ProductLots companyId={product.companyId} productId={product.id} /></div>}
          {product.tracking === 'SERIAL' && <div className={record.wide}><ProductSerials companyId={product.companyId} productId={product.id} sku={product.sku} /></div>}
        </>
      )
    case 'history':
      return <div className={record.wide}><StockHistory companyId={product.companyId} id={product.id} serialized={product.tracking === 'SERIAL'} /></div>
    case 'kardex':
      return <div className={record.wide}><StockKardex product={product} /></div>
    case 'audit':
      return <div className={record.wide}><RecordHistory companyId={product.companyId} documentType="PRODUCT" documentId={product.id} /></div>
    case 'info':
      return (
        <>
          <ProductDataField label={common('type')} value={PRODUCT_TYPE_LABELS[product.type]} />
          {product.parentId !== null && <ParentItem companyId={product.companyId} id={product.parentId} />}
          {product.attributes.map(({ name, values }) => <ProductDataField key={name} label={name} value={values.join(', ')} />)}
          <ProductClassification product={product} />
          {canSeeCosts && <ProductDataField label={t('cost')} value={product.cost && formatMoney(product.cost)} />}
          <ProductDataField label={t('priceBeforeTax')} value={formatMoney(product.price)} />
          <ProductDataField label="ITBIS" value={TAX_OPTION_LABELS[taxOptionOf(product)]} />
          <ProductDataField label={t('finalPrice')} value={formatMoney(product.finalPrice)} />
          {canSeeCosts && <ProductDataField label={t('grossProfit')} value={product.grossProfit && formatMoney(product.grossProfit)} />}
          {canSeeCosts && <ProductDataField label={t('grossMargin')} value={formatMargin(product.grossMargin)} />}
          <ProductDataField label={doc('unit')} value={PRODUCT_UNIT_LABELS[product.unit]} />
          {!product.hasVariants && <ProductDataField label={t('barcode')} value={product.barcode} />}
          {product.units.map((other) => <ProductDataField key={other.unit} label={unitLabel(other.unit, other.factor)} value={describeUnit(other)} />)}
          <ProductDataField label={common('description')} value={product.description} />
          {!product.hasVariants && <ProductDataField label={t('forSale')} value={yesNo(product.availableForSale)} />}
          {!product.hasVariants && <ProductDataField label={t('forPurchase')} value={yesNo(product.availableForPurchase)} />}
        </>
      )
  }
}

function ProductClassification({ product }: { product: ProductDetail }) {
  const { pathOf, brandNameOf } = useProductCatalog(product.companyId)
  return (
    <>
      <ProductDataField label={common('category')} value={product.categoryId && pathOf(product.categoryId)} />
      <ProductDataField label={t('brand')} value={product.brandId && brandNameOf(product.brandId)} />
    </>
  )
}

/** The item a variant belongs to. */
function ParentItem({ companyId, id }: { companyId: number; id: string }) {
  const { data, isLoading } = useGetProductQuery({ companyId, id })
  return <RecordField label={t('variantOf')} value={<Link to={`/products/${id}`}>{data?.name ?? (isLoading ? common('loading') : t('nameNotAvailable'))}</Link>} />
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
