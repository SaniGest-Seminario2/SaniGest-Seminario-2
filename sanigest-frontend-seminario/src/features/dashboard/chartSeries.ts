import { formatBusinessDate } from '@/shared/lib/businessDate'
import type { Bucket, Granularity } from './model/days'
import styles from './Dashboard.module.css'

const MONTHS = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic']

/** Series del gráfico de ventas, en el orden fijo de la paleta (slot 1 contado, slot 2 crédito). */
export const SERIES = [
  { key: 'cash', label: 'Contado', className: styles.s1, swatch: styles.swatch1 },
  { key: 'credit', label: 'Crédito', className: styles.s2, swatch: styles.swatch2 },
] as const

/** Series de "Ventas y gastos por mes", con los mismos dos colores de la paleta. */
export const MONTHLY_SERIES = [
  { key: 'sales', label: 'Ventas', className: styles.s1, swatch: styles.swatch1 },
  { key: 'costs', label: 'Compras y gastos', className: styles.s2, swatch: styles.swatch2 },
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

