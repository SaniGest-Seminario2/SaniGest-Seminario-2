import { translator } from '@/shared/i18n'
import { calculateLineAmounts, taxableOf, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'

const t = translator('invoices')

/**
 * Notice for a line that is sold for less than what the item costs, after its discount and without ITBIS; `null` if it is not, or if
 * the person cannot see the cost. It does not stop the sale.
 */
export function belowCostNotice({ unitPrice, discountPercent }: { unitPrice: string; discountPercent: string }, cost: string | null | undefined): string | null {
  if (cost == null) return null
  const price = taxableOf(calculateLineAmounts({ quantity: '1', unitPrice, discountPercent: discountPercent.trim() || '0', itbisRate: '0' }))
  return toCents(price) < toCents(cost) ? t('belowCost', { price: formatMoney(price), cost: formatMoney(cost) }) : null
}
