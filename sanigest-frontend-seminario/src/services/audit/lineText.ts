import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'

const t = translator('audit')

const SEPARATOR = ' | '
const QUANTITY = /^(-?\d+(?:\.\d+)?)(?: x (-?\d+(?:\.\d+)?))?$/
const ORIGINAL_PRICE = /^=(\d+(?:\.\d+)?)$/
const DISCOUNT = /^-(\d+(?:\.\d+)?)%$/
const ITBIS = /^\+(\d+(?:\.\d+)?)%$/

/** A line of a document as the log stores it: `product | quantity x price | =price before changing it by hand | -discount% | +ITBIS% | lot | serials`. */
export function parseLine(text: string): { product: string; detail: string } {
  const parts = text.split(SEPARATOR)
  // The name may also have the separator: the quantity says where it ends.
  const quantityAt = parts.findIndex((part, index) => index > 0 && QUANTITY.test(part))
  if (quantityAt === -1) return { product: text, detail: '' }
  return { product: parts.slice(0, quantityAt).join(SEPARATOR), detail: parts.slice(quantityAt).map(describePart).join(' · ') }
}

function describePart(part: string, index: number): string {
  const [, quantity, price] = index === 0 ? QUANTITY.exec(part) ?? [] : []
  if (quantity) return price ? t('quantityAt', { quantity: formatQuantity(quantity), price: formatMoney(price) }) : formatQuantity(quantity)
  const [, originalPrice] = ORIGINAL_PRICE.exec(part) ?? []
  if (originalPrice) return t('lineOriginalPrice', { price: formatMoney(originalPrice) })
  const [, discount] = DISCOUNT.exec(part) ?? []
  if (discount) return t('lineDiscount', { percent: discount })
  const [, itbis] = ITBIS.exec(part) ?? []
  return itbis ? t('lineItbis', { percent: itbis }) : part
}
