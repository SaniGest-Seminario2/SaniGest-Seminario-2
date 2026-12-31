import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('products')

/** `OPENING`: stock the product already had when the history was activated. */
export type StockMovementKind = StockMovement['kind']
/** Row of `GET /products/{id}/stock-movements`, from most recent to oldest. */
export type StockMovement = Schemas['StockMovementBody']
export const STOCK_MOVEMENT_LABELS: Readonly<Record<StockMovementKind, string>> = {
  INITIAL: t('movement_INITIAL'), OPENING: t('movement_OPENING'), PURCHASE: t('movement_PURCHASE'),
  SALE: t('movement_SALE'), CUSTOMER_RETURN: t('movement_CUSTOMER_RETURN'), SUPPLIER_RETURN: t('movement_SUPPLIER_RETURN'),
  ADJUSTMENT: t('movement_ADJUSTMENT'), REVALUATION: t('movement_REVALUATION'),
  TRANSFER_OUT: t('movement_TRANSFER_OUT'), TRANSFER_IN: t('movement_TRANSFER_IN'),
}
export const STOCK_MOVEMENT_KINDS = Object.keys(STOCK_MOVEMENT_LABELS) as readonly StockMovementKind[]
export type KardexEntry = Schemas['KardexEntryBody']
/** Page of `GET /products/{id}/kardex`, from oldest to most recent. */
export type KardexPage = Schemas['KardexPageBody']
export type KardexParams = { companyId: number; id: string; from?: string; to?: string; warehouseId?: string; kind?: StockMovementKind }
export type RevalueStockRequest = { productId: string; unitCost: string; reason: string }
export type StockRevaluation = Schemas['StockRevaluationBody']
export const REVALUATION_REASON_MAX = 500
