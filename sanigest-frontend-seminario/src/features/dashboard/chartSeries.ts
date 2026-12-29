import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import type { Bucket, Granularity } from './model/days'
import styles from './Dashboard.module.css'

const t = translator('dashboard')

const MONTHS = t('monthsShort').split(' ')

/** Series del gráfico de ventas, en el orden fijo de la paleta (slot 1 contado, slot 2 crédito). */
export const SERIES = [
  { key: 'cash', label: t('cash'), className: styles.s1, swatch: styles.swatch1 },
  { key: 'credit', label: t('credit'), className: styles.s2, swatch: styles.swatch2 },
] as const

/** Series de "Ventas y gastos por mes", con los mismos dos colores de la paleta. */
export const MONTHLY_SERIES = [
  { key: 'sales', label: t('sales'), className: styles.s1, swatch: styles.swatch1 },
  { key: 'costs', label: t('costs'), className: styles.s2, swatch: styles.swatch2 },
] as const

/** `"2026-12-01"` → `"dic 26"`. */
export const monthLabel = (day: string) => `${MONTHS[Number(day.slice(5, 7)) - 1]} ${day.slice(2, 4)}`

/** Etiqueta corta del eje: "05/12" por día o semana, "dic 26" por mes. */
export function bucketLabel(b: Bucket, g: Granularity): string {
  if (g === 'month') return monthLabel(b.from)
  return `${b.from.slice(8, 10)}/${b.from.slice(5, 7)}`
}
export const bucketTitle = (b: Bucket, g: Granularity) =>
  g === 'day' ? formatBusinessDate(b.from) : `${formatBusinessDate(b.from)} – ${formatBusinessDate(b.to)}`

