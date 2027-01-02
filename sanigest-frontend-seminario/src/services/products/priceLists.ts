import { translator } from '@/shared/i18n'
import { formatBusinessDate } from '@/shared/lib/businessDate'
import { trimPercent } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import type { PriceList, PriceListInput, PriceListItem } from '@/types/priceLists'

const t = translator('products')

export const PRICE_LIST_NAME_MAX = 100
export const PRICE_LIST_ITEMS_MAX = 1000

/** What the form edits of a list; its items are as the server sends them. */
export type PriceListDraft = {
  name: string
  active: boolean
  validFrom: string
  validTo: string
  customerCategories: PriceListInput['customerCategories']
  items: readonly PriceListItem[]
}

export const EMPTY_PRICE_LIST: PriceListDraft = { name: '', active: true, validFrom: '', validTo: '', customerCategories: [], items: [] }

export const toPriceListDraft = (list: PriceList): PriceListDraft => ({
  name: list.name, active: list.active, validFrom: list.validFrom ?? '', validTo: list.validTo ?? '',
  customerCategories: list.customerCategories, items: list.items,
})

export const toPriceListInput = (draft: PriceListDraft): PriceListInput => ({
  name: draft.name.trim(), active: draft.active, customerCategories: draft.customerCategories,
  ...(draft.validFrom && { validFrom: draft.validFrom }), ...(draft.validTo && { validTo: draft.validTo }),
  items: draft.items.map(({ productId, categoryId, fixedPrice, percent, minQuantity }) => ({
    ...(productId && { productId }), ...(categoryId && { categoryId }), ...(fixedPrice && { fixedPrice }), ...(percent && { percent }),
    ...(minQuantity && { minQuantity }),
  })),
})

/** Identifies a price in its list: an item or a category has one from each quantity. */
export const priceListItemKey = ({ productId, categoryId, minQuantity }: PriceListItem) => `${productId ?? categoryId}:${minQuantity ?? '0'}`

/** "RD$ 500.00", "10% menos", "5% más" or "Precio del catálogo". */
export function describePrice({ fixedPrice, percent }: Pick<PriceListItem, 'fixedPrice' | 'percent'>): string {
  if (fixedPrice !== null) return formatMoney(fixedPrice)
  const amount = trimPercent((percent ?? '0').replace('-', ''))
  if (Number(amount) === 0) return t('ownPrice')
  return percent?.startsWith('-') ? t('percentLess', { percent: amount }) : t('percentMore', { percent: amount })
}

/** When it is valid: "Del 01/12/2026 al 31/12/2026", with only one of the days, or always. */
export function describeValidity({ validFrom, validTo }: Pick<PriceList, 'validFrom' | 'validTo'>): string {
  if (validFrom && validTo) return t('validBetween', { from: formatBusinessDate(validFrom), to: formatBusinessDate(validTo) })
  if (validFrom) return t('validSince', { date: formatBusinessDate(validFrom) })
  return validTo ? t('validUntil', { date: formatBusinessDate(validTo) }) : t('alwaysValid')
}
