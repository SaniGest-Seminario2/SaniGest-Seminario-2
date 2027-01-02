import { PERCENT_MESSAGE, QUANTITY_MESSAGE, MONEY_MESSAGE, decimalsMessage } from '@/shared/forms/decimalFields'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { toCents } from '@/shared/lib/decimal'
import { normalizeMoney } from '@/shared/lib/money'
import { normalizeQuantity, QUANTITY_MAX_DECIMALS, quantityScale } from '@/shared/lib/quantity'
import { priceListItemKey, type PriceListDraft } from '@/services/products/priceLists'
import type { PriceListItem } from '@/types/priceLists'

const server = translator('server')
const t = translator('products')

/** Problems by field, with the names the server uses for them. */
export type Problems = Readonly<Record<string, string>>

export function priceListProblems({ name, validFrom, validTo }: PriceListDraft): Problems {
  return {
    ...(name.trim() === '' && { name: REQUIRED }),
    ...(validFrom && validTo && validFrom > validTo && { validTo: t('validToBeforeFrom') }),
  }
}

export const PRICE_KINDS = ['FIXED', 'DISCOUNT', 'INCREASE'] as const
export type PriceKind = (typeof PRICE_KINDS)[number]

/** What is typed of a price. `amount`: the price, or the percentage without its sign. */
export type PriceListItemDraft = {
  target: 'PRODUCT' | 'CATEGORY'
  productId: string
  productName: string | null
  categoryId: string
  kind: PriceKind
  amount: string
  minQuantity: string
}

export const toItemDraft = (item?: PriceListItem): PriceListItemDraft => ({
  target: item?.categoryId ? 'CATEGORY' : 'PRODUCT', productId: item?.productId ?? '', productName: item?.productName ?? null,
  categoryId: item?.categoryId ?? '', kind: item?.fixedPrice ? 'FIXED' : item?.percent && !item.percent.startsWith('-') ? 'INCREASE' : 'DISCOUNT',
  amount: item?.fixedPrice ?? item?.percent?.replace('-', '') ?? '', minQuantity: item?.minQuantity ?? '',
})

const MAX_PERCENT: Readonly<Record<Exclude<PriceKind, 'FIXED'>, bigint>> = { DISCOUNT: 10_000n, INCREASE: 100_000n }

/** The price as the server stores it, or its problems. `others`: the rest of the prices of the list. */
export function parseItem(draft: PriceListItemDraft, others: readonly PriceListItem[]): { item: PriceListItem } | { problems: Problems } {
  const problems: Record<string, string> = {}
  const product = draft.target === 'PRODUCT'
  if (product && !draft.productId) problems.productId = REQUIRED
  if (!product && !draft.categoryId) problems.categoryId = REQUIRED
  const amount = draft.amount.trim() === '' ? null : normalizeMoney(draft.amount)
  if (draft.amount.trim() === '') problems.amount = REQUIRED
  else if (amount === null) problems.amount = draft.kind === 'FIXED' ? MONEY_MESSAGE : PERCENT_MESSAGE
  else if (draft.kind !== 'FIXED' && (toCents(amount) === 0n || toCents(amount) > MAX_PERCENT[draft.kind])) {
    problems.amount = draft.kind === 'DISCOUNT' ? t('discountRange') : t('increaseRange')
  }
  const typed = draft.minQuantity.trim()
  const quantity = typed === '' ? null : normalizeQuantity(typed)
  if (typed !== '' && quantity === null) problems.minQuantity = QUANTITY_MESSAGE
  else if (quantity !== null && quantityScale(quantity) > QUANTITY_MAX_DECIMALS) problems.minQuantity = decimalsMessage(QUANTITY_MAX_DECIMALS)
  const item: PriceListItem = {
    productId: product ? draft.productId : null, productName: product ? draft.productName : null, productSku: null,
    categoryId: product ? null : draft.categoryId, fixedPrice: draft.kind === 'FIXED' ? amount : null,
    percent: draft.kind === 'FIXED' || amount === null ? null : draft.kind === 'DISCOUNT' ? `-${amount}` : amount,
    minQuantity: quantity === null || /^0(?:\.0*)?$/.test(quantity) ? null : quantity,
  }
  if (Object.keys(problems).length === 0 && others.some((other) => priceListItemKey(other) === priceListItemKey(item))) {
    problems.minQuantity = server('priceListItemRepeated')
  }
  return Object.keys(problems).length > 0 ? { problems } : { item }
}
