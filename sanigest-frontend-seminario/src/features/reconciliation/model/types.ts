import type { MovementOrigin } from '@/features/movements/model/types'
import type { Page } from '@/shared/api'
import { addDays } from '@/shared/lib/businessDate'

/**
 * Contrato de la conciliación bancaria (docs/bank-reconciliation.md del backend). Los importes llevan signo: positivo,
 * entra en la cuenta. Si cambia algo, se actualizan este archivo y el mock (src/mocks/reconciliation.ts) en el mismo PR.
 */

/** Ingreso o egreso visto desde la cuenta que se concilia. */
export type AccountMovement = {
  id: string
  number: string
  date: string
  concept: string
  party: string | null
  reference: string | null
  amount: string
  origin: MovementOrigin
}

/** Línea del estado de cuenta. */
export type StatementLine = {
  id: string
  date: string
  description: string
  reference: string | null
  amount: string
  /** Con los que está conciliada; vacío si está pendiente. */
  movements: AccountMovement[]
  /** Única coincidencia de una pendiente. */
  suggestion: AccountMovement | null
  /** Los dos, `null` si está pendiente. */
  reconciledBy: string | null
  reconciledAt: string | null
}

export type Reconciliation = Page<StatementLine> & {
  /** De todo el período, sin el filtro de estado. */
  summary: {
    lines: number
    pendingLines: number
    suggestedLines: number
    pendingMovements: number
    /** Entradas menos salidas según el banco y según lo registrado. */
    statementNet: string
    movementsNet: string
    difference: string
  }
  /** El plan permite importar y conciliar. */
  included: boolean
}

export const LINE_STATUSES = ['PENDING', 'RECONCILED'] as const
export type LineStatus = (typeof LINE_STATUSES)[number]

export type Period = { from: string; to: string }
export type AccountPeriod = Period & { companyId: number; accountId: string }

/** `occurrence`: 1, 2… entre las líneas idénticas del archivo. */
export type StatementRow = { date: string; description: string; reference: string | null; amount: string; occurrence: number }

const MAX_MONTHS = 3
/** Días que caben siempre en {@link MAX_MONTHS} meses. */
const SAFE_DAYS = 88

/** El mismo límite que el servidor. */
export function isTooLong({ from, to }: Period): boolean {
  const [y, m, d] = from.split('-').map(Number)
  const lastDay = new Date(Date.UTC(y, m - 1 + MAX_MONTHS + 1, 0)).getUTCDate()
  return to >= new Date(Date.UTC(y, m - 1 + MAX_MONTHS, Math.min(d, lastDay))).toISOString().slice(0, 10)
}

/** Período que muestra esas fechas; si no caben, las más recientes. */
export function periodOf(dates: readonly string[]): Period | null {
  if (dates.length === 0) return null
  const sorted = [...dates].sort()
  const to = sorted[sorted.length - 1]
  const earliest = addDays(to, -SAFE_DAYS)
  return { from: sorted[0] > earliest ? sorted[0] : earliest, to }
}
