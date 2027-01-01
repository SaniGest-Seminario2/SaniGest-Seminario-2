import { amountsOf, calculateLineAmounts, percentOf, subtractMoney, sumAmounts, toCents, type LineAmounts } from '@/shared/lib/decimal'

/**
 * Amounts of a purchase. The arithmetic and the rounding rule are in `@/shared/lib/decimal` (shared with
 * invoicing); here only the names of the purchase fields are adapted.
 */

export { addMoney, fromCents, halfOf, subtractMoney, sumAmounts, toCents } from '@/shared/lib/decimal'

export type LineValues = { quantity: string; unitCost: string; discountPercent: string; itbisRate: string }

export const calculateLine = ({ unitCost, ...rest }: LineValues): LineAmounts => calculateLineAmounts({ ...rest, unitPrice: unitCost })

/** Amount without ITBIS of an expense or of an asset's lines, with the discount already applied. */
export function netAmount(values: { type: 'EXPENSE'; expense: { amount: string; itbisRate: string } } | { type: 'ASSET'; lines: LineValues[] }): string {
  const { subtotal, discount } = values.type === 'EXPENSE' ? calculateExpense(values.expense) : sumAmounts(values.lines.map(calculateLine))
  return subtractMoney(subtotal, discount)
}

/** An expense is an amount without ITBIS, without a discount. */
export function calculateExpense({ amount, itbisRate }: { amount: string; itbisRate: string }): LineAmounts {
  const subtotal = toCents(amount)
  return amountsOf(subtotal, 0n, percentOf(subtotal, itbisRate))
}
