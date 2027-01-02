import type { Schemas } from './api'
import type { CustomerCategory } from './customers'

/** Contract: docs/api/products.md, "Price lists" (catalog-service). */

export type PriceList = Schemas['PriceListBody']
export type PriceListSummary = Schemas['PriceListSummaryBody']
/** Price of an item or of a category: a fixed one, or a percentage of the item's own (`"-10"` is 10 % less). */
export type PriceListItem = Schemas['PriceListItemBody']

export type PriceListItemInput = {
  productId?: string
  categoryId?: string
  fixedPrice?: string
  percent?: string
  /** Without it, any quantity. */
  minQuantity?: string
}

/** A price of a file: like {@link PriceListItemInput}, with the product by its SKU. */
export type ImportedPrice = Omit<PriceListItemInput, 'productId'> & { sku?: string }

export type PriceListInput = {
  name: string
  active: boolean
  /** Both days included; without them, no limit. */
  validFrom?: string
  validTo?: string
  /** Each category of customers has one list at most. */
  customerCategories: CustomerCategory[]
  items: PriceListItemInput[]
}
