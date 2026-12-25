import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { METHOD_LABELS, type MovementRow } from './types'

const SIGNS = { INCOME: '+ ', EXPENSE: '− ', INTERNAL_TRANSFER: '' } as const

/** `"+ RD$ 54,870.00"`, `"− RD$ 21,450.00"`; una transferencia interna va sin signo. */
export const signedAmount = ({ type, amount }: Pick<MovementRow, 'type' | 'amount'>) => SIGNS[type] + formatMoney(amount)

/** Una operación de contado antigua no guardó el medio; una transferencia interna no lo lleva (`null`). */
export const NO_METHOD = 'No especificado'
export const methodLabel = ({ type, method }: Pick<MovementRow, 'type' | 'method'>) =>
  (method ? METHOD_LABELS[method] : type === 'INTERNAL_TRANSFER' ? null : NO_METHOD)

/** Ancho de cada barra (0–100, con 2 decimales) respecto del mayor importe. Solo la proporción pasa a `number`. */
export function barWidths(amounts: readonly string[]): number[] {
  const cents = amounts.map(toCents)
  const max = cents.reduce((a, b) => (b > a ? b : a), 1n)
  return cents.map((c) => Number((c * 10_000n) / max) / 100)
}

/** Toast tras registrar un movimiento manual. */
export const registeredToast = (number: string) => `Movimiento ${number} registrado`
