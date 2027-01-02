import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Badge, type Column } from '@/components/ui'
import type { StockLot } from '@/types/inventory'
import { expiryStatus, lotName, soonDays } from '@/services/inventory/lots'

const t = translator('inventory')
const doc = translator('documents')
const products = translator('products')

export const lotColumn: Column<StockLot> = { key: 'lot', header: doc('lot'), render: (lot) => lotName(lot.lot) }

/** `alertDays`: those of the company's settings. */
export const lotStockColumns = (alertDays: readonly number[]): readonly Column<StockLot>[] => [
  { key: 'expiresOn', header: t('expiresOn'), render: (lot) => (lot.expiresOn ? formatBusinessDate(lot.expiresOn) : '—') },
  { key: 'onHand', header: products('stock'), align: 'end', render: (lot) => formatQuantity(lot.onHand) },
  { key: 'reserved', header: t('reserved'), align: 'end', render: (lot) => formatQuantity(lot.reserved) },
  { key: 'available', header: t('available'), align: 'end', render: (lot) => formatQuantity(lot.available) },
  {
    key: 'status', header: doc('status'),
    render: (lot) => {
      const { tone, label } = expiryStatus(lot.expiresOn, soonDays(alertDays))
      return <Badge tone={tone}>{label}</Badge>
    },
  },
]
