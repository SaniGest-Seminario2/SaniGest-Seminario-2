import { STOCK_STATUS_LABELS } from '@/features/products/model/types'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { Badge, type Column } from '@/shared/ui'
import type { StockLevel } from '../api/inventoryApi'

const t = translator('inventory')
const doc = translator('documents')
const products = translator('products')

const EMPTY = '—'
const optional = (value: string | null) => (value === null ? EMPTY : formatQuantity(value))
const TONES = { AVAILABLE: 'success', AT_MINIMUM: 'warning', LOW: 'danger', OUT_OF_STOCK: 'danger' } as const

export const warehouseColumn = (nameOf: (id: string) => string | null): Column<{ warehouseId: string }> =>
  ({ key: 'warehouse', header: t('warehouse'), render: (l) => nameOf(l.warehouseId) ?? EMPTY })

const expiredColumn: Column<StockLevel> = { key: 'expired', header: t('expired'), align: 'end', render: (l) => formatQuantity(l.expired) }

/** What expired is only shown if there is something expired: most companies do not control lots. */
export const quantityColumns = (rows: readonly StockLevel[] = []): readonly Column<StockLevel>[] => [
  { key: 'onHand', header: products('stock'), align: 'end', render: (l) => formatQuantity(l.onHand) },
  { key: 'reserved', header: t('reserved'), align: 'end', render: (l) => formatQuantity(l.reserved) },
  ...(rows.some((l) => l.expired !== '0') ? [expiredColumn] : []),
  { key: 'available', header: t('available'), align: 'end', render: (l) => formatQuantity(l.available) },
  { key: 'minStock', header: t('minimum'), align: 'end', render: (l) => optional(l.minStock) },
  { key: 'maxStock', header: t('maximum'), align: 'end', render: (l) => optional(l.maxStock) },
  { key: 'location', header: products('location'), render: (l) => l.location ?? EMPTY },
  { key: 'status', header: doc('status'), render: (l) => <Badge tone={TONES[l.stockStatus]}>{STOCK_STATUS_LABELS[l.stockStatus]}</Badge> },
]
