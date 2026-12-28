import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { METHOD_LABELS, type AccountBalance, type MovementRow } from './types'

const SIGNS = { INCOME: '+ ', EXPENSE: '− ', INTERNAL_TRANSFER: '' } as const

/** `"+ RD$ 54,870.00"`, `"− RD$ 21,450.00"`; una transferencia interna va sin signo. */
export const signedAmount = ({ type, amount }: Pick<MovementRow, 'type' | 'amount'>) => SIGNS[type] + formatMoney(amount)

/** Etiqueta de un movimiento anulado, en el listado y en su detalle. */
export const VOIDED = 'Anulado'

/** `"340 KB"`, `"1.2 MB"`. */
export const fileSize = (bytes: number) =>
  (bytes < 1024 * 1024 ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`)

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

export const NO_STARTING_BALANCES = 'Para ver los saldos, indica el saldo de partida de cada cuenta en "Cuentas".'
export const BEFORE_BALANCES = 'El período es anterior al saldo de partida de las cuentas.'
export const ONLY_DATES = 'Los saldos dependen solo de las fechas, no de los demás filtros.'

/** Lo que hay que saber para leer los saldos: qué cuentas activas faltan y que los demás filtros no cuentan. */
export function balanceNotes(accounts: readonly AccountBalance[], { filtered, canManage }: { filtered: boolean; canManage: boolean }): string[] {
  const missing = accounts.filter((a) => a.active && a.closingBalance === null).map((a) => a.name)
  if (accounts.every((a) => a.closingBalance === null)) {
    if (accounts.some((a) => a.startingBalance !== null)) return [BEFORE_BALANCES]
    return canManage ? [NO_STARTING_BALANCES] : []
  }
  return [
    ...(missing.length > 0 ? [`Los saldos no incluyen: ${missing.join(', ')} (sin saldo de partida en este período).`] : []),
    ...(filtered ? [ONLY_DATES] : []),
  ]
}
