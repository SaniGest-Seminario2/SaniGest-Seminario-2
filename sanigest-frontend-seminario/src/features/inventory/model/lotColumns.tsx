import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Badge, type Column } from '@/shared/ui'
import type { StockLot } from '../api/inventoryApi'
import { expiryStatus, lotName } from './lots'

const t = translator('inventory')
const doc = translator('documents')
const products = translator('products')

export const lotColumn: Column<StockLot> = { key: 'lot', header: doc('lot'), render: (l) => lotName(l.lot) }

export const lotStockColumns: readonly Column<StockLot>[] = [
  { key: 'expiresOn', header: t('expiresOn'), render: (l) => (l.expiresOn ? formatBusinessDate(l.expiresOn) : '—') },
  { key: 'onHand', header: products('stock'), align: 'end', render: (l) => formatQuantity(l.onHand) },
  { key: 'reserved', header: t('reserved'), align: 'end', render: (l) => formatQuantity(l.reserved) },
  { key: 'available', header: t('available'), align: 'end', render: (l) => formatQuantity(l.available) },
  {
    key: 'status', header: doc('status'),
    render: (l) => {
      const { tone, label } = expiryStatus(l.expiresOn)
      return <Badge tone={tone}>{label}</Badge>
    },
  },
]
