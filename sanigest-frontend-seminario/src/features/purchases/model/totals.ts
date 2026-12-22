import { amountsOf, calculateLineAmounts, percentOf, toCents, type Amounts } from '@/shared/lib/decimal'

/**
 * Importes de una compra. La aritmética y la regla de redondeo están en `@/shared/lib/decimal` (las comparte con
 * facturación); aquí solo se adaptan los nombres de los campos de compras.
 */

export { addMoney, fromCents, halfOf, subtractMoney, sumAmounts, toCents } from '@/shared/lib/decimal'

export type LineValues = { quantity: string; unitCost: string; discountPercent: string; itbisRate: string }

export const calculateLine = ({ unitCost, ...rest }: LineValues): Amounts => calculateLineAmounts({ ...rest, unitPrice: unitCost })

/** Un gasto es un importe sin ITBIS, sin descuento. */
export function calculateExpense({ amount, itbisRate }: { amount: string; itbisRate: string }): Amounts {
  const subtotal = toCents(amount)
  return amountsOf(subtotal, 0n, percentOf(subtotal, itbisRate))
}
