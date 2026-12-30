import { Link } from 'react-router'
import { useGetProductsQuery } from '@/features/products/api/productsApi'
import { STOCK_STATUS_LABELS, type StockStatus } from '@/features/products/model/types'
import { locale, translator } from '@/shared/i18n'
import { Badge } from '@/shared/ui'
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
  const failed = queries.some((q) => q.error && !q.currentData)
  const ready = !failed && queries.every((q) => q.currentData)
  const total = queries.reduce((n, q) => n + (q.currentData?.totalElements ?? 0), 0)
  const products = queries.flatMap((q) => q.currentData?.items ?? []).slice(0, ROWS)
  return (
    <Card title={t('lowStock')}
      subtitle={ready && total > 0 ? t('lowStockSummary', { count: total, out: out.currentData!.totalElements }) : undefined}
      actions={ready && total > 0 && <Link to="/products">{t('viewProducts')}</Link>}>
      {failed && <CardError onRetry={() => queries.forEach((q) => void q.refetch())}>{t('lowStockFailed')}</CardError>}
      {!ready && !failed && <div className={styles.listSkeleton} aria-label={t('loadingLowStock')} />}
      {ready && total === 0 && <p className={styles.empty}>{t('noLowStock')}</p>}
      {ready && total > 0 && (
        <ul className={styles.rows} aria-label={t('lowStockList')}>
          {products.map((p) => (
            <li key={p.id}>
              <div>
                <Link to={`/products/${p.id}`}>{p.name}</Link>
                <small>{t('stockLeft', { stock: quantity.format(Number(p.currentStock ?? 0)), minimum: quantity.format(Number(p.minStock ?? 0)) })}</small>
              </div>
              {p.stockStatus && <Badge tone={TONES[p.stockStatus]}>{STOCK_STATUS_LABELS[p.stockStatus]}</Badge>}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}
