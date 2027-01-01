import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Badge, type Column } from '@/components/ui'
import type { StockLot } from '@/types/inventory'
import { expiryStatus, lotName, soonDays } from '@/services/inventory/lots'

const t = translator('inventory')
const doc = translator('documents')
const products = translator('products')

export const lotColumn: Column<StockLot> = { key: 'lot', header: doc('lot'), render: (l) => lotName(l.lot) }

/** `alertDays`: those of the company's settings. */
export const lotStockColumns = (alertDays: readonly number[]): readonly Column<StockLot>[] => [
  { key: 'expiresOn', header: t('expiresOn'), render: (l) => (l.expiresOn ? formatBusinessDate(l.expiresOn) : '—') },
  { key: 'onHand', header: products('stock'), align: 'end', render: (l) => formatQuantity(l.onHand) },
  { key: 'reserved', header: t('reserved'), align: 'end', render: (l) => formatQuantity(l.reserved) },
  { key: 'available', header: t('available'), align: 'end', render: (l) => formatQuantity(l.available) },
  {
    key: 'status', header: doc('status'),
    render: (l) => {
      const { tone, label } = expiryStatus(l.expiresOn, soonDays(alertDays))
      return <Badge tone={tone}>{label}</Badge>
    },
  },
]
