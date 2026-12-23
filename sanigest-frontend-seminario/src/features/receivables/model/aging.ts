import type { AgingBucket, ReceivablesTotals } from './types'

/**
 * Antigüedad de una cuenta por cobrar, con la misma regla que el servidor. `today` es la fecha de negocio
 * (`AAAA-MM-DD`) en la zona horaria de la empresa: se recibe, nunca se calcula aquí, para que sea determinista.
 */

const DAY_MS = 86_400_000
const utc = (isoDate: string) => {
  const [y, m, d] = isoDate.split('-').map(Number)
  return Date.UTC(y, m - 1, d)
}

/** Días entre dos fechas de negocio (`to` − `from`). */
export const daysBetween = (from: string, to: string) => Math.round((utc(to) - utc(from)) / DAY_MS)

/** Días de atraso: 0 si no tiene saldo o si vence hoy o después. */
export function daysOverdue(dueDate: string, balance: string, today: string): number {
  if (!hasBalance(balance)) return 0
  return Math.max(0, daysBetween(dueDate, today))
}

/** Vencida: saldo > 0 y vencimiento anterior a hoy (vence hoy → aún no). */
export const isOverdue = (dueDate: string, balance: string, today: string) => daysOverdue(dueDate, balance, today) > 0

/** Tramo de antigüedad, o `null` si ya no tiene saldo. */
export function agingOf(dueDate: string, balance: string, today: string): AgingBucket | null {
  if (!hasBalance(balance)) return null
  const days = daysOverdue(dueDate, balance, today)
  if (days === 0) return 'CURRENT'
  if (days <= 30) return 'D1_30'
  if (days <= 60) return 'D31_60'
  if (days <= 90) return 'D61_90'
  return 'D90_PLUS'
}

/** Saldo > 0 (`"0.00"`, `"0"` y vacío no cuentan). */
export const hasBalance = (balance: string) => /[1-9]/.test(balance)

/** Campo de `summary` de cada tramo: el filtro de antigüedad y sus indicadores. */
export const AGING_SUMMARY_FIELD = {
  CURRENT: 'current', D1_30: 'd1_30', D31_60: 'd31_60', D61_90: 'd61_90', D90_PLUS: 'd90Plus',
} as const satisfies Record<AgingBucket, keyof ReceivablesTotals>
