import { RecordLink } from '@/components/common/RecordLink'
import { Badge, type Column } from '@/components/ui'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, STOCK_STATUS_LABELS, type ProductListItem, type StockStatus } from '@/types/products'
import styles from './productColumns.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

const EMPTY = '—'
const STOCK_CLASSES: Readonly<Record<StockStatus, string>> = {
  AVAILABLE: styles.ok, AT_MINIMUM: styles.minimum, LOW: styles.low, OUT_OF_STOCK: styles.low,
}

/** Inactive rules; after that, whatever stock is missing. */
function statusTone({ status, stockStatus }: ProductListItem) {
  if (status !== 'ACTIVE') return 'neutral'
  if (stockStatus === 'LOW' || stockStatus === 'OUT_OF_STOCK') return 'danger'
  return stockStatus === 'AT_MINIMUM' ? 'warning' : 'success'
}

/** Those of a list of items; each screen takes the ones it needs by their key. */
export const PRODUCT_COLUMNS: readonly Column<ProductListItem>[] = [
  { key: 'sku', header: 'SKU', render: (product) => <span className={styles.sku}>{product.sku}</span> },
  {
    key: 'name', header: t('item'),
    render: (product) => (
      <>
        <RecordLink to={`/products/${product.id}`}>{product.name}</RecordLink>
        {product.variantCount > 0 && <small className={styles.variants}>{t('variantCount', { count: product.variantCount })}</small>}
      </>
    ),
  },
  { key: 'type', header: common('type'), render: (product) => PRODUCT_TYPE_LABELS[product.type] },
  { key: 'cost', header: t('cost'), align: 'end', render: (product) => (product.cost === null ? EMPTY : formatMoney(product.cost)) },
  { key: 'price', header: t('priceBeforeTax'), align: 'end', render: (product) => formatMoney(product.price) },
  { key: 'minStock', header: t('minStock'), align: 'end', render: (product) => (product.minStock === null ? EMPTY : formatQuantity(product.minStock)) },
  {
    key: 'currentStock', header: t('currentStock'), align: 'end',
    render: (product) => (
      <span className={product.stockStatus ? STOCK_CLASSES[product.stockStatus] : styles.none}>
        {product.currentStock === null ? EMPTY : formatQuantity(product.currentStock)}
      </span>
    ),
  },
  {
    key: 'status', header: doc('status'),
    render: (product) => (
      <Badge tone={statusTone(product)}>
        {[PRODUCT_STATUS_LABELS[product.status], product.stockStatus && STOCK_STATUS_LABELS[product.stockStatus]].filter(Boolean).join(' · ')}
      </Badge>
    ),
  },
]
