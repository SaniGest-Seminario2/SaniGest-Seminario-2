import { Link } from 'react-router'
import { useGetProductsQuery } from '@/apis/products/productsApi'
import { STOCK_STATUS_LABELS, type StockStatus } from '@/types/products'
import { locale, translator } from '@/shared/i18n'
import { Badge } from '@/components/ui'
import { Card, CardError } from './Card'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

const ROWS = 5
const quantity = new Intl.NumberFormat(locale, { maximumFractionDigits: 4 })
const TONES = { OUT_OF_STOCK: 'danger', LOW: 'warning', AT_MINIMUM: 'info', AVAILABLE: 'neutral' } as const satisfies Record<StockStatus, string>

/**
 * Active products to restock: out of stock, below the minimum and at the minimum, in that order. The list filters by
 * a single status, so they are three queries. The stock changes asynchronously: it is always requested on opening.
 */
export function LowStockCard({ companyId }: { companyId: number }) {
  const options = { skip: !companyId, refetchOnMountOrArgChange: true }
  const args = { companyId, size: ROWS, status: 'ACTIVE' } as const
  const out = useGetProductsQuery({ ...args, stockStatus: 'OUT_OF_STOCK' }, options)
  const low = useGetProductsQuery({ ...args, stockStatus: 'LOW' }, options)
  const minimum = useGetProductsQuery({ ...args, stockStatus: 'AT_MINIMUM' }, options)
  const queries = [out, low, minimum]
  const failed = queries.some((query) => query.error && !query.currentData)
  const ready = !failed && queries.every((query) => query.currentData)
  const total = queries.reduce((total, query) => total + (query.currentData?.totalElements ?? 0), 0)
  const products = queries.flatMap((query) => query.currentData?.items ?? []).slice(0, ROWS)
  return (
    <Card title={t('lowStock')}
      subtitle={ready && total > 0 ? t('lowStockSummary', { count: total, out: out.currentData!.totalElements }) : undefined}
      actions={ready && total > 0 && <Link to="/products">{t('viewProducts')}</Link>}>
      {failed && <CardError onRetry={() => queries.forEach((query) => void query.refetch())}>{t('lowStockFailed')}</CardError>}
      {!ready && !failed && <div className={styles.listSkeleton} aria-label={t('loadingLowStock')} />}
      {ready && total === 0 && <p className={styles.empty}>{t('noLowStock')}</p>}
      {ready && total > 0 && (
        <ul className={styles.rows} aria-label={t('lowStockList')}>
          {products.map((product) => (
            <li key={product.id}>
              <div>
                <Link to={`/products/${product.id}`}>{product.name}</Link>
                <small>{t('stockLeft', { stock: quantity.format(Number(product.currentStock ?? 0)), minimum: quantity.format(Number(product.minStock ?? 0)) })}</small>
              </div>
              {product.stockStatus && <Badge tone={TONES[product.stockStatus]}>{STOCK_STATUS_LABELS[product.stockStatus]}</Badge>}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}
