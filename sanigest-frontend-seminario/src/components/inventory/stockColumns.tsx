import { STOCK_STATUS_LABELS } from '@/types/products'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { Badge, type Column } from '@/components/ui'
import type { StockLevel } from '@/types/inventory'

const t = translator('inventory')
const doc = translator('documents')
const products = translator('products')

const EMPTY = '—'
const formatOptionalQuantity = (value: string | null) => (value === null ? EMPTY : formatQuantity(value))
const TONES = { AVAILABLE: 'success', AT_MINIMUM: 'warning', LOW: 'danger', OUT_OF_STOCK: 'danger' } as const

export const warehouseColumn = (nameOf: (id: string) => string | null): Column<{ warehouseId: string }> =>
  ({ key: 'warehouse', header: t('warehouse'), render: (level) => nameOf(level.warehouseId) ?? EMPTY })

const expiredColumn: Column<StockLevel> = { key: 'expired', header: t('expired'), align: 'end', render: (level) => formatQuantity(level.expired) }

/** What expired is only shown if there is something expired: most companies do not control lots. */
export const quantityColumns = (rows: readonly StockLevel[] = []): readonly Column<StockLevel>[] => [
  { key: 'onHand', header: products('stock'), align: 'end', render: (level) => formatQuantity(level.onHand) },
  { key: 'reserved', header: t('reserved'), align: 'end', render: (level) => formatQuantity(level.reserved) },
  ...(rows.some((row) => row.expired !== '0') ? [expiredColumn] : []),
  { key: 'available', header: t('available'), align: 'end', render: (level) => formatQuantity(level.available) },
  { key: 'minStock', header: t('minimum'), align: 'end', render: (level) => formatOptionalQuantity(level.minStock) },
  { key: 'maxStock', header: t('maximum'), align: 'end', render: (level) => formatOptionalQuantity(level.maxStock) },
  { key: 'location', header: products('location'), render: (level) => level.location ?? EMPTY },
  { key: 'status', header: doc('status'), render: (level) => <Badge tone={TONES[level.stockStatus]}>{STOCK_STATUS_LABELS[level.stockStatus]}</Badge> },
]
