import type { StockStatus } from './products'
import type { Schemas } from './api'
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

export type StockLevel = Schemas['StockLevelBody']
export type StockLot = Schemas['StockLotBody']
export type StockSerial = Schemas['StockSerialBody']
export type StockLotParams = {
  companyId: number
  warehouseId?: string
  productId?: string
  /** Lot, name, SKU or barcode. */
  query?: string
  /** Last date, included: those that do not expire are left out. */
  expiresUntil?: string
  page?: number
  size?: number
}
export type StockSerialParams = Omit<StockLotParams, 'expiresUntil'> & { status?: StockSerial['status'] }
export type StockLevelParams = {
  companyId: number
  warehouseId?: string
  productId?: string
  /** Name, SKU or barcode. */
  query?: string
  stockStatus?: StockStatus
  /** Also, with 0, the products that have never been in the warehouse. */
  allProducts?: boolean
  page?: number
  size?: number
}
export type StockLimitsInput = { minStock: string; maxStock: string; location: string }

export type StockTransfer = Schemas['StockTransferBody']
export type StockTransferLine = Schemas['StockTransferLineBody']
export type StockTransferStatus = StockTransfer['status']
/** `serials`: of a product that has them, one for each unit. A draft may lack them. */
export type TransferQuantity = { productId: string; quantity: string; serials?: string[] }
/** Without the `lot` of a line, what expires first. */
export type TransferDraft = { fromWarehouseId: string; toWarehouseId: string; notes?: string; lines: (TransferQuantity & { lot?: string })[] }
/** `version`: that of the transfer whoever does it is seeing. */
export type TransferAction =
  | { action: 'send' | 'cancel'; body: { version: number } }
  | { action: 'receive'; body: { version: number; lines: TransferQuantity[] } }
  | { action: 'close'; body: { version: number; reason: string } }
