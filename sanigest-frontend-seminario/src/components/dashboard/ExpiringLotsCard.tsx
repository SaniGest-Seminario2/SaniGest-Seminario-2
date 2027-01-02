import { Link } from 'react-router'
import { useGetStockLotsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLot } from '@/types/inventory'
import { expiryStatus, lotName } from '@/services/inventory/lots'
import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Badge } from '@/components/ui'
import { Card, CardError } from './Card'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

const ROWS = 5

/** The closer the date, the stronger the color: danger from the last warning on, information at the first one. */
function toneOf(expiresOn: string | null, alertDays: readonly number[], today: string) {
  const reached = alertDays.filter((days) => expiresOn !== null && expiresOn <= addDays(today, days)).length
  if (reached === alertDays.length) return 'danger'
  return reached > 1 ? 'warning' : 'info'
}

/**
 * Lots with stock that expired or are about to, by the days of the company's settings. Most companies do not control
 * lots: with nothing to warn about, there is no card.
 */
export function ExpiringLotsCard({ companyId, alertDays }: { companyId: number; alertDays: readonly number[] }) {
  const today = todayIso()
  const days = Math.max(...alertDays)
  const { currentData, error, refetch } = useGetStockLotsQuery(
    { companyId, page: 0, size: ROWS, expiresUntil: addDays(today, days) }, { skip: !companyId, refetchOnMountOrArgChange: true })
  if (!currentData && error) return <Card title={t('expiring')}><CardError onRetry={() => void refetch()}>{t('expiringFailed')}</CardError></Card>
  if (!currentData || currentData.totalElements === 0) return null
  return (
    <Card title={t('expiring')} subtitle={t('expiringSummary', { count: currentData.totalElements, days })}
      actions={<Link to="/inventory/lots">{t('viewLots')}</Link>}>
      <ul className={styles.rows} aria-label={t('expiring')}>
        {currentData.items.map((stockLot: StockLot) => (
          <li key={`${stockLot.productId}:${stockLot.warehouseId}:${stockLot.lot ?? ''}`}>
            <div>
              <Link to={`/products/${stockLot.productId}`}>{stockLot.productName}</Link>
              <small>{t('expiringLot', { lot: lotName(stockLot.lot), quantity: formatQuantity(stockLot.onHand) })}</small>
            </div>
            <Badge tone={toneOf(stockLot.expiresOn, alertDays, today)}>{expiryStatus(stockLot.expiresOn, days, today).label}</Badge>
          </li>
        ))}
      </ul>
    </Card>
  )
}
