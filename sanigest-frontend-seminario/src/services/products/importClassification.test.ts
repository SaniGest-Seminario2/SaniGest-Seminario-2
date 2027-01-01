import { describe, expect, it } from 'vitest'
import type { ProductBrand, ProductCategory } from '@/types/products'
import { templateSheets } from '@/services/data-import/importColumns'
import { categoryOptions, type ProductCatalog } from './categories'
import { classify, missingClassification, NOT_REGISTERED, SUBCATEGORY_NEEDS_CATEGORY } from './importClassification'
import { productImport } from './productImport'

const category = (id: string, changes: Partial<ProductCategory>): ProductCategory =>
  ({ id, companyId: 1, systemCode: null, name: null, parentId: null, kind: 'PRODUCT', active: true, version: 0, ...changes })
const brand = (id: string, name: string, active = true): ProductBrand => ({ id, companyId: 1, name, active, version: 0 })

const CATALOG: ProductCatalog = {
  categories: [
    category('tech', { systemCode: 'TECHNOLOGY' }), category('other', { systemCode: 'OTHER', kind: 'BOTH' }),
    category('goods', { systemCode: 'MERCHANDISE', name: 'Ferretería' }), category('old', { name: 'Vieja', active: false }),
    category('laptops', { name: 'Portátiles', parentId: 'tech' }), category('mine', { name: 'Portátiles', parentId: 'goods' }),
  ],
  brands: [brand('hp', 'HP'), brand('gone', 'Nestlé', false)],
}
const names = (category = '', subcategory = '', brand = '') => ({ category, subcategory, brand })
const problemsOf = (...values: Parameters<typeof names>) => classify(names(...values), 'PRODUCT', CATALOG).errors

describe('from the names of a file to the categories and brands of the company', () => {
  it('finds them without accents or case, in any language, and "Otros" when there is none', () => {
    for (const name of ['tecnologia', 'Technology', 'TECHNOLOGY']) expect(classify(names(name), 'PRODUCT', CATALOG).categoryId).toBe('tech')
    expect(classify(names('Technology', 'portatiles', 'hp'), 'PRODUCT', CATALOG)).toEqual({ categoryId: 'laptops', brandId: 'hp', errors: {} })
    expect(classify(names('ferreteria', 'Portátiles'), 'PRODUCT', CATALOG).categoryId).toBe('mine')
    expect(classify(names(), 'SERVICE', CATALOG).categoryId).toBe('other')
  })

  it('says what is wrong with each one; a renamed category no longer answers to its old name', () => {
    expect(problemsOf('Mercancías')).toEqual({ category: NOT_REGISTERED })
    expect(problemsOf('Tecnología', 'Tabletas', 'Dell')).toEqual({ subcategory: NOT_REGISTERED, brand: NOT_REGISTERED })
    expect(problemsOf('', 'Tabletas')).toEqual({ subcategory: SUBCATEGORY_NEEDS_CATEGORY })
    expect(problemsOf('Vieja', '', 'Nestle')).toEqual({ category: 'La categoría está inactiva', brand: 'La marca está inactiva' })
    expect(classify(names('Tecnología'), 'SERVICE', CATALOG).errors).toEqual({ category: 'No corresponde al tipo de artículo' })
    expect(problemsOf('x'.repeat(101)).category).not.toBe(NOT_REGISTERED)
  })

  it('gathers what is missing once, for the types that use it', () => {
    const rows = [
      { type: '', ...names('Tecnología', 'Tabletas', 'Dell') }, { type: 'PRODUCT', ...names('technology', 'TABLETAS', 'DELL') },
      { type: '', ...names('Repuestos', 'Motores') }, { type: 'SERVICE', ...names('repuestos') }, { type: 'SERVICE', ...names('Tecnología', 'Soporte') },
      { type: '', ...names('Vieja', 'Nueva') },
    ]
    expect(missingClassification(rows, CATALOG)).toEqual({
      categories: [{ name: 'Repuestos', kind: 'BOTH' }],
      subcategories: [
        { name: 'Tabletas', kind: 'PRODUCT', parentName: 'Tecnología', parentId: 'tech' },
        { name: 'Motores', kind: 'PRODUCT', parentName: 'Repuestos', parentId: null },
      ],
      brands: ['Dell'],
    })
  })
})

it('a select offers the active ones of the type, and the inactive one the item already has', () => {
  expect(categoryOptions(CATALOG.categories, 'PRODUCT', '').map(({ label }) => label))
    .toEqual(['Ferretería', 'Ferretería › Portátiles', 'Otros', 'Tecnología', 'Tecnología › Portátiles'])
  expect(categoryOptions(CATALOG.categories, 'SERVICE', 'old').map(({ label }) => label)).toEqual(['Otros', 'Vieja (inactiva)'])
})

it('the template proposes the company\u2019s names, unless Excel cannot list them', () => {
  const columnOf = (catalog: ProductCatalog, header: string) =>
    templateSheets('Artículos', productImport(2, catalog).columns)[0].columns.find((column) => column.header === header)
  expect(columnOf(CATALOG, 'Categoría')).toMatchObject({ options: ['Ferretería', 'Otros', 'Tecnología'], open: true })
  expect(columnOf(CATALOG, 'Marca')).toMatchObject({ options: ['HP'], open: true })
  for (const name of ['Papel, cartón', 'x'.repeat(256)]) {
    expect(columnOf({ ...CATALOG, brands: [brand('b', name)] }, 'Marca')?.options).toBeUndefined()
  }
})
