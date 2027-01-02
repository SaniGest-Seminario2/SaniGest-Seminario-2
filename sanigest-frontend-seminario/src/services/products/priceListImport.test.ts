import { describe, expect, it } from 'vitest'
import { missingColumns, readContent } from '@/services/data-import/importColumns'
import type { ProductCatalog } from './categories'
import { PRICE_COLUMNS, priceListImport, type PriceImportField } from './priceListImport'

const category = (id: string, name: string, parentId: string | null = null) =>
  ({ id, name, systemCode: null, parentId, kind: 'SERVICE' as const, active: true, version: 0 })
const CATALOG = { categories: [category('c1', 'Redes'), category('c2', 'Cables', 'c1')], brands: [] } as unknown as ProductCatalog

const EMPTY: Record<PriceImportField, string> = { sku: '', category: '', subcategory: '', fixedPrice: '', percent: '', minQuantity: '' }
const spec = priceListImport(CATALOG)
const parse = (values: Partial<Record<PriceImportField, string>>) => spec.parse({ ...EMPTY, ...values })

describe('prices of a file', () => {
  it('are for an item by its code, or for a category by its name', () => {
    expect(parse({ sku: 'TIN-001', fixedPrice: '1,250.5' })).toEqual({ request: { sku: 'TIN-001', fixedPrice: '1250.50' } })
    expect(parse({ category: 'redes', percent: '-10', minQuantity: '10' })).toEqual({ request: { categoryId: 'c1', percent: '-10.00', minQuantity: '10' } })
    expect(parse({ category: 'Redes', subcategory: 'CABLES', percent: '5 %' })).toEqual({ request: { categoryId: 'c2', percent: '5.00' } })
  })

  it('say in each column what is wrong', () => {
    expect(parse({})).toEqual({ errors: { sku: 'Elige un artículo o una categoría', fixedPrice: 'Indica un precio o un porcentaje', percent: 'Es obligatorio' } })
    expect(parse({ sku: 'A', category: 'Redes', fixedPrice: '1' })).toEqual({ errors: { sku: 'Elige un artículo o una categoría' } })
    expect(parse({ sku: 'A', fixedPrice: '1', percent: '2' })).toEqual({ errors: { fixedPrice: 'Indica un precio o un porcentaje' } })
    expect(parse({ sku: 'A', percent: '-101' })).toEqual({ errors: { percent: 'Debe ser mayor que 0 y hasta 100' } })
    expect(Object.keys((parse({ category: 'Otra cosa', percent: '-5' }) as { errors: object }).errors)).toEqual(['category'])
    expect(Object.keys((parse({ sku: 'A', fixedPrice: '1.250,50' }) as { errors: object }).errors)).toEqual(['fixedPrice'])
  })

  it('do not guess a percentage that Excel stored as a fraction', () => {
    for (const percent of ['-0.1', '0.15', '-.5']) expect(parse({ sku: 'A', percent })).toHaveProperty('errors.percent')
  })

  it('are repeated when they are for the same thing from the same quantity', () => {
    const keyOf = (values: Partial<Record<PriceImportField, string>>) => spec.identity((parse(values) as { request: object }).request).key
    expect(keyOf({ sku: 'A', fixedPrice: '1' })).toBe(keyOf({ sku: 'a', fixedPrice: '2', minQuantity: '0' }))
    expect(keyOf({ sku: 'A', fixedPrice: '1' })).not.toBe(keyOf({ sku: 'A', fixedPrice: '1', minQuantity: '5' }))
  })

  it('need a row of headers, even if none of them is mandatory', () => {
    const sheet = (...rows: string[][]) => rows.map((cells, index) => ({ number: index + 1, cells }))
    expect(readContent(sheet(['Precios 2027'], ['SKU', 'Porcentaje'], ['A', '-5']), PRICE_COLUMNS).rows[0].values).toEqual({ ...EMPTY, sku: 'A', percent: '-5' })
    expect(() => readContent(sheet(['A', '-5']), PRICE_COLUMNS)).toThrow(missingColumns(PRICE_COLUMNS.map(({ header }) => header)))
  })
})
