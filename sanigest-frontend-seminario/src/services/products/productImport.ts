import { columnTexts, inEveryLanguage, optionNames, optionsOf, type ImportColumn } from '@/services/data-import/importColumns'
import type { ImportSpec } from '@/services/data-import/importFile'
import { issuesByField } from '@/services/data-import/issuesByField'
import { AMBIGUOUS_AMOUNT, amountOf, hasDecimalComma } from '@/services/data-import/cellValues'
import { translator } from '@/shared/i18n'
import { toCreateProductRequest } from './productMappers'
import { PRODUCT_FORM_DEFAULTS, productSchema, type ProductFormInput } from '@/schemas/products'
import {
  EXEMPT, PRODUCT_CATEGORY_LABELS, PRODUCT_STATUS_LABELS, PRODUCT_TYPE_LABELS, PRODUCT_UNIT_LABELS, TAX_OPTION_LABELS, unitsOf,
  type CreateProductRequest, type ProductType,
} from '@/types/products'

const t = translator('products')

type Field = 'name' | 'sku' | 'type' | 'category' | 'barcode' | 'unit' | 'description' | 'cost' | 'price' | 'taxRate'
  | 'initialStock' | 'minStock' | 'maxStock' | 'location' | 'status'

export const ONLY_PRODUCT = t('onlyProducts')

const text = translator('imports')

export const PRODUCT_COLUMNS: readonly ImportColumn<Field>[] = [
  { field: 'name', ...columnTexts('itemName'), required: true, width: 34, example: text('example_item') },
  { field: 'sku', ...columnTexts('sku'), width: 16, text: true, example: 'TIN-001' },
  {
    field: 'type', ...columnTexts('itemType'), width: 12, example: PRODUCT_TYPE_LABELS.PRODUCT,
    options: optionsOf(PRODUCT_TYPE_LABELS, optionNames('products', 'type')),
  },
  {
    field: 'category', ...columnTexts('category', 'productCategory'), width: 24, example: PRODUCT_CATEGORY_LABELS.TECHNOLOGY,
    options: optionsOf(PRODUCT_CATEGORY_LABELS, optionNames('products', 'category')),
  },
  { field: 'price', ...columnTexts('price'), required: true, width: 16, example: '1250.00' },
  { field: 'cost', ...columnTexts('cost'), width: 16, example: '850.00' },
  {
    field: 'taxRate', ...columnTexts('tax'), width: 18, example: '18%',
    options: [
      { value: '18.00', label: '18%', aliases: ['18', '0.18', ...inEveryLanguage('imports', 'alias_taxed')] },
      { value: '16.00', label: '16%', aliases: ['16', '0.16'] },
      { value: '0.00', label: text('taxZero'), aliases: ['0'] },
      { value: EXEMPT, label: TAX_OPTION_LABELS.EXEMPT, aliases: ['E', ...inEveryLanguage('documents', 'exempt')] },
    ],
  },
  {
    field: 'unit', ...columnTexts('unit'), width: 14, example: PRODUCT_UNIT_LABELS.BOX,
    options: optionsOf(PRODUCT_UNIT_LABELS, optionNames('documents', 'unit')),
  },
  { field: 'initialStock', ...columnTexts('openingStock'), width: 16, example: '24' },
  { field: 'minStock', ...columnTexts('minStock'), width: 14, example: '5' },
  { field: 'maxStock', ...columnTexts('maxStock'), width: 14, example: '100' },
  { field: 'location', ...columnTexts('location'), width: 18, example: text('example_location') },
  { field: 'barcode', ...columnTexts('barcode'), width: 18, text: true, example: '7460000001234' },
  { field: 'description', ...columnTexts('description'), width: 34, example: text('example_description') },
  {
    field: 'status', ...columnTexts('status'), width: 12, example: PRODUCT_STATUS_LABELS.ACTIVE,
    options: optionsOf(PRODUCT_STATUS_LABELS, optionNames('common', 'status')),
  },
]

const STOCK_FIELDS = ['initialStock', 'minStock', 'maxStock', 'location'] as const
const AMOUNT_FIELDS = ['price', 'cost'] as const
const QUANTITY_FIELDS = ['initialStock', 'minStock', 'maxStock'] as const

/** `quantityDecimals`: the ones the company settings accept. */
export const productImport = (quantityDecimals: number): ImportSpec<Field, CreateProductRequest> => ({
  columns: PRODUCT_COLUMNS,
  parse: (values) => {
    const type = (values.type || 'PRODUCT') as ProductType
    const errors: Partial<Record<Field, string>> = {}
    for (const field of [...AMOUNT_FIELDS, ...QUANTITY_FIELDS]) if (hasDecimalComma(values[field])) errors[field] = AMBIGUOUS_AMOUNT
    if (type === 'SERVICE') for (const field of [...STOCK_FIELDS, 'barcode'] as const) if (values[field]) errors[field] = ONLY_PRODUCT
    const trackInventory = type === 'PRODUCT' && STOCK_FIELDS.some((field) => values[field] !== '')
    const parsed = productSchema(quantityDecimals).safeParse({
      ...PRODUCT_FORM_DEFAULTS, ...values, type, trackInventory,
      category: values.category || 'OTHER',
      unit: values.unit || unitsOf(type)[0],
      price: amountOf(values.price),
      cost: amountOf(values.cost) || '0.00',
      taxRate: values.taxRate || '18.00',
      initialStock: values.initialStock || '0',
      minStock: values.minStock || '0',
      status: values.status || 'ACTIVE',
    } as ProductFormInput)
    if (parsed.success && Object.keys(errors).length === 0) return { request: toCreateProductRequest(parsed.data) }
    return { errors: { ...(parsed.error ? issuesByField<Field>(parsed.error) : {}), ...errors } }
  },
  identity: ({ sku, name }) => (sku
    ? { key: `sku:${sku.toLowerCase()}`, field: 'sku' }
    : { key: `name:${name.toLowerCase()}`, field: 'name' }),
  // A generated code cannot take the one another row of the file carries.
  first: ({ sku }) => sku !== undefined,
})
