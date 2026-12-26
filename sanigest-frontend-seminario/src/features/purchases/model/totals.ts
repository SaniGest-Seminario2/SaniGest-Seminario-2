import { amountsOf, calculateLineAmounts, percentOf, subtractMoney, sumAmounts, toCents, type Amounts } from '@/shared/lib/decimal'

/**
 * Importes de una compra. La aritmética y la regla de redondeo están en `@/shared/lib/decimal` (las comparte con
 * facturación); aquí solo se adaptan los nombres de los campos de compras.
 */

export { addMoney, fromCents, halfOf, subtractMoney, sumAmounts, toCents } from '@/shared/lib/decimal'

export type LineValues = { quantity: string; unitCost: string; discountPercent: string; itbisRate: string }

export const calculateLine = ({ unitCost, ...rest }: LineValues): Amounts => calculateLineAmounts({ ...rest, unitPrice: unitCost })

/** Importe sin ITBIS de un gasto o de las líneas de un activo, ya con el descuento. */
export function netAmount(v: { type: 'EXPENSE'; expense: { amount: string; itbisRate: string } } | { type: 'ASSET'; lines: LineValues[] }): string {
  const { subtotal, discount } = v.type === 'EXPENSE' ? calculateExpense(v.expense) : sumAmounts(v.lines.map(calculateLine))
  return subtractMoney(subtotal, discount)
}

/** Un gasto es un importe sin ITBIS, sin descuento. */
export function calculateExpense({ amount, itbisRate }: { amount: string; itbisRate: string }): Amounts {
  const subtotal = toCents(amount)
  return amountsOf(subtotal, 0n, percentOf(subtotal, itbisRate))
}
