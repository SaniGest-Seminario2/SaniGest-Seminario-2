import { translator } from '@/shared/i18n'
import { toCents } from '@/shared/lib/decimal'
import type { CostType, ExpenseCategory } from '@/types/purchases'
import type { PurchaseType } from '@/types/documents'

const t = translator('purchases')

/** Data of the 606 that is proposed when registering; same rule as the backend's `CostType.defaultFor` and `Purchase`. */

export function defaultCostType(type: PurchaseType, category: ExpenseCategory): CostType {
  if (type === 'PURCHASE') return 'COST_OF_SALES'
  if (type === 'ASSET') return 'ASSET_ACQUISITION'
  return category === 'RENT' ? 'LEASES' : 'WORK_SUPPLIES_SERVICES'
}

/** What was bought in an expense or an asset. With `BOTH` it is stated which part is services. */
export const NATURES = ['SERVICES', 'GOODS', 'BOTH'] as const
export type PurchaseNature = (typeof NATURES)[number]
export const NATURE_LABELS: Readonly<Record<PurchaseNature, string>> = { SERVICES: t('nature_SERVICES'), GOODS: t('nature_GOODS'), BOTH: t('nature_BOTH') }

export const defaultNature = (type: PurchaseType): PurchaseNature => (type === 'EXPENSE' ? 'SERVICES' : 'GOODS')

/** What is stored → what is chosen. An amount of zero (incomplete draft) says nothing: the type's usual one stays. */
export function natureOf(type: PurchaseType, goods: string, services: string): PurchaseNature {
  if (toCents(goods) === 0n && toCents(services) === 0n) return defaultNature(type)
  if (toCents(services) === 0n) return 'GOODS'
  return toCents(goods) === 0n ? 'SERVICES' : 'BOTH'
}
