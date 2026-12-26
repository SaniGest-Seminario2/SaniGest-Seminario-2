import { toCents } from '@/shared/lib/decimal'
import type { CostType, ExpenseCategory, PurchaseType } from './types'

/** Datos del 606 que se proponen al registrar; misma regla que `CostType.defaultFor` y `Purchase` del backend. */

export function defaultCostType(type: PurchaseType, category: ExpenseCategory): CostType {
  if (type === 'PURCHASE') return 'COST_OF_SALES'
  if (type === 'ASSET') return 'ASSET_ACQUISITION'
  return category === 'RENT' ? 'LEASES' : 'WORK_SUPPLIES_SERVICES'
}

/** Qué se compró en un gasto o un activo. Con `BOTH` se indica qué parte son servicios. */
export const NATURES = ['SERVICES', 'GOODS', 'BOTH'] as const
export type Nature = (typeof NATURES)[number]
export const NATURE_LABELS: Readonly<Record<Nature, string>> = { SERVICES: 'Servicios', GOODS: 'Bienes', BOTH: 'Bienes y servicios' }

export const defaultNature = (type: PurchaseType): Nature => (type === 'EXPENSE' ? 'SERVICES' : 'GOODS')

/** Lo guardado → lo que se elige. Un importe en cero (borrador incompleto) no dice nada: queda lo habitual del tipo. */
export function natureOf(type: PurchaseType, goods: string, services: string): Nature {
  if (toCents(goods) === 0n && toCents(services) === 0n) return defaultNature(type)
  if (toCents(services) === 0n) return 'GOODS'
  return toCents(goods) === 0n ? 'SERVICES' : 'BOTH'
}
