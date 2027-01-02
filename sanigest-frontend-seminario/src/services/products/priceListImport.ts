import { AMBIGUOUS_AMOUNT, hasDecimalComma } from '@/services/data-import/cellValues'
import { columnTexts, type ImportColumn } from '@/services/data-import/importColumns'
import type { ImportSpec } from '@/services/data-import/importFile'
import { parseItem, type PriceKind } from '@/schemas/priceLists'
import { translator } from '@/shared/i18n'
import { SYSTEM_CATEGORY_LABELS } from '@/types/products'
import type { ImportedPrice } from '@/types/priceLists'
import { categoryName, sortCategories, type ProductCatalog } from './categories'
import { classify } from './importClassification'

const t = translator('products')
const server = translator('server')
const text = translator('imports')

export type PriceImportField = 'sku' | 'category' | 'subcategory' | 'fixedPrice' | 'percent' | 'minQuantity'

export const PRICE_COLUMNS: readonly ImportColumn<PriceImportField>[] = [
  { field: 'sku', ...columnTexts('sku', 'priceSku'), width: 18, text: true, example: 'TIN-001' },
  { field: 'category', ...columnTexts('category', 'priceCategory'), width: 24, example: SYSTEM_CATEGORY_LABELS.TECHNOLOGY },
  { field: 'subcategory', ...columnTexts('subcategory', 'priceSubcategory'), width: 22, example: text('example_subcategory') },
  { field: 'fixedPrice', ...columnTexts('price', 'listPrice'), width: 18, example: '1250.00' },
  { field: 'percent', ...columnTexts('percent'), width: 14, example: '-10' },
  { field: 'minQuantity', ...columnTexts('minQuantity'), width: 18, example: '10' },
]

const NUMBERS = ['fixedPrice', 'percent', 'minQuantity'] as const

/** `"-10 %"` → what the form of a price asks for. */
function toAmount(fixedPrice: string, percent: string): { kind: PriceKind; amount: string } {
  if (fixedPrice) return { kind: 'FIXED', amount: fixedPrice }
  const typed = percent.replace(/[%\s]/g, '')
  return { kind: typed.startsWith('-') ? 'DISCOUNT' : 'INCREASE', amount: typed.replace(/^[-+]/, '') }
}

/** A cell with the percentage format of Excel arrives as `-0.1`, and it is not known whether it is 10 % or 0.1 %. */
const isFraction = (percent: string) => /^[-+]?0?\.\d*[1-9]/.test(percent)

/** Prices of a list: of an item by its code, or of a category by its name. `catalog`: the categories the file can name. */
export const priceListImport = (catalog: ProductCatalog): ImportSpec<PriceImportField, ImportedPrice> => ({
  columns: PRICE_COLUMNS.map((column) => (column.field !== 'category' ? column : {
    ...column, suggestions: sortCategories(catalog.categories).filter(({ parentId, active }) => parentId === null && active).map(categoryName),
  })),
  parse: (values) => {
    const errors: Partial<Record<PriceImportField, string>> = {}
    const ofCategory = values.category !== '' || values.subcategory !== ''
    const classified = ofCategory ? classify({ ...values, brand: '' }, null, catalog) : null
    Object.assign(errors, classified?.errors)
    if (ofCategory === (values.sku !== '')) errors.sku = server('priceListItemTarget')
    if ((values.fixedPrice === '') === (values.percent === '')) errors.fixedPrice = server('priceListItemValue')
    else if (isFraction(values.percent)) errors.percent = t('percentFraction')
    for (const field of NUMBERS) if (hasDecimalComma(values[field])) errors[field] = AMBIGUOUS_AMOUNT
    const parsed = parseItem({
      target: ofCategory ? 'CATEGORY' : 'PRODUCT', productId: values.sku, productName: null, categoryId: classified?.categoryId ?? '',
      ...toAmount(values.fixedPrice, values.percent), minQuantity: values.minQuantity,
    }, [])
    if ('problems' in parsed) {
      const { amount, minQuantity } = parsed.problems
      return { errors: { ...(amount && { [values.fixedPrice ? 'fixedPrice' : 'percent']: amount }), ...(minQuantity && { minQuantity }), ...errors } }
    }
    if (Object.keys(errors).length > 0) return { errors }
    const { productId: sku, categoryId, fixedPrice, percent, minQuantity } = parsed.item
    return {
      request: {
        ...(sku && { sku }), ...(categoryId && { categoryId }), ...(fixedPrice && { fixedPrice }), ...(percent && { percent }),
        ...(minQuantity && { minQuantity }),
      },
    }
  },
  identity: ({ sku, categoryId, minQuantity = '0' }) => ({ key: `${sku?.toLowerCase() ?? categoryId}:${Number(minQuantity)}`, field: 'minQuantity' }),
})
