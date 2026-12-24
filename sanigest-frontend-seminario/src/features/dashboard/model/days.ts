import { addDays } from '@/shared/lib/businessDate'
import { fromCents, toCents } from '@/shared/lib/decimal'
import { daysBetween } from './period'
import type { DailySale } from './types'

export type Granularity = 'day' | 'week' | 'month'
export const GRANULARITY_LABELS: Readonly<Record<Granularity, string>> = { day: 'por día', week: 'por semana', month: 'por mes' }

/** Un grupo del gráfico (un día, una semana de lunes a domingo o un mes), con los montos ya sumados. */
export type Bucket = { key: string; from: string; to: string; count: number; total: string; cash: string; credit: string }

/** Hasta 45 días se agrupa por día; hasta 6 meses, por semana; más, por mes. Así nunca hay más de ~45 columnas. */
export function granularityOf(from: string, to: string): Granularity {
  const span = daysBetween(from, to)
  return span <= 45 ? 'day' : span <= 190 ? 'week' : 'month'
}

const weekday = (day: string) => (new Date(`${day}T00:00:00Z`).getUTCDay() + 6) % 7
const startOf = (day: string, g: Granularity) =>
  g === 'day' ? day : g === 'week' ? addDays(day, -weekday(day)) : `${day.slice(0, 7)}-01`

/**
 * Agrupa las ventas diarias del rango. Los grupos sin ventas van en cero (no se esconden huecos) y los extremos se
 * recortan al rango: la primera semana puede empezar a mitad de semana.
 */
export function bucketize(from: string, to: string, days: readonly DailySale[], g: Granularity = granularityOf(from, to)): Bucket[] {
  const buckets = new Map<string, { from: string; to: string; count: number; total: bigint; cash: bigint; credit: bigint }>()
  for (let day = from, guard = 0; day <= to && guard < 400; day = addDays(day, 1), guard++) {
    const key = startOf(day, g)
    const b = buckets.get(key)
    if (b) b.to = day
    else buckets.set(key, { from: day, to: day, count: 0, total: 0n, cash: 0n, credit: 0n })
  }
  for (const d of days) {
    const b = buckets.get(startOf(d.day, g))
    if (!b || d.day < from || d.day > to) continue
    b.count += d.count
    b.total += toCents(d.total)
    b.cash += toCents(d.cash)
    b.credit += toCents(d.credit)
  }
  return [...buckets].map(([key, b]) => ({
    key, from: b.from, to: b.to, count: b.count, total: fromCents(b.total), cash: fromCents(b.cash), credit: fromCents(b.credit),
  }))
}

/** Tope "redondo" del eje (1, 2 o 5 × 10ⁿ) por encima del máximo. */
export function niceMax(value: number): number {
  if (value <= 0) return 1
  const exp = 10 ** Math.floor(Math.log10(value))
  return ([1, 2, 5, 10].find((m) => m * exp >= value) ?? 10) * exp
}

/** Variación porcentual; `null` si no hay base para comparar. */
export function changeOf(current: string, previous: string): number | null {
  const prev = Number(previous)
  if (!(prev > 0)) return null
  return (Number(current) - prev) / prev
}
