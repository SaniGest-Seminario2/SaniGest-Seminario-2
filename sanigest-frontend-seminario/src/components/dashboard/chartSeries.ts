import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import type { SalesBucket, ChartGranularity } from '@/services/dashboard/salesByPeriod'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

const MONTHS = t('monthsShort').split(' ')

/** Series of the sales chart, in the palette's fixed order (slot 1 cash, slot 2 credit). */
export const SERIES = [
  { key: 'cash', label: t('cash'), className: styles.s1, swatch: styles.swatch1 },
  { key: 'credit', label: t('credit'), className: styles.s2, swatch: styles.swatch2 },
] as const

/** Series of "Ventas y gastos por mes", with the same two colors of the palette. */
export const MONTHLY_SERIES = [
  { key: 'sales', label: t('sales'), className: styles.s1, swatch: styles.swatch1 },
  { key: 'costs', label: t('costs'), className: styles.s2, swatch: styles.swatch2 },
] as const

/** `"2026-12-01"` → `"dic 26"`. */
export const monthLabel = (day: string) => `${MONTHS[Number(day.slice(5, 7)) - 1]} ${day.slice(2, 4)}`

/** Short label of the axis: "05/12" by day or week, "dic 26" by month. */
export function bucketLabel(bucket: SalesBucket, granularity: ChartGranularity): string {
  if (granularity === 'month') return monthLabel(bucket.from)
  return `${bucket.from.slice(8, 10)}/${bucket.from.slice(5, 7)}`
}
export const bucketTitle = (bucket: SalesBucket, granularity: ChartGranularity) =>
  granularity === 'day' ? formatBusinessDate(bucket.from) : `${formatBusinessDate(bucket.from)} – ${formatBusinessDate(bucket.to)}`

