import { delay, http } from 'msw'
import { acceptsType, categoryPath } from '@/services/products/categories'
import { apiBaseUrl } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import {
  SYSTEM_CATEGORY_LABELS, type CategoryKind, type ProductBrand, type ProductCategory, type ProductType, type SystemCategoryCode,
} from '@/types/products'
import { companyOf, maskedConflict, normalizeText, NOT_FOUND, respondWith } from './mockSupport'

/** Simulated categories and brands of each company, with the server's rules and error codes. Each one starts with the system's. */

const server = translator('server')
const SYSTEM_KINDS: Readonly<Record<SystemCategoryCode, CategoryKind>> = {
  OFFICE_SUPPLIES: 'PRODUCT', TECHNOLOGY: 'PRODUCT', MERCHANDISE: 'PRODUCT', FOOD_AND_BEVERAGES: 'PRODUCT',
  CONSULTING: 'SERVICE', MAINTENANCE: 'SERVICE', PROFESSIONAL_SERVICES: 'SERVICE', OTHER: 'BOTH',
}
const SYSTEM_CODES = Object.keys(SYSTEM_KINDS) as SystemCategoryCode[]

const categories = new Map<number, ProductCategory[]>()
const brands = new Map<number, ProductBrand[]>()

/** Id of a system category, always the same. */
export const mockCategoryId = (companyId: number, code: SystemCategoryCode) =>
  `00000000-0000-4000-b000-${String(companyId).padStart(4, '0')}${String(SYSTEM_CODES.indexOf(code)).padStart(8, '0')}`

function categoriesOf(companyId: number): ProductCategory[] {
  let current = categories.get(companyId)
  if (!current) {
    categories.set(companyId, current = SYSTEM_CODES.map((systemCode) => ({
      id: mockCategoryId(companyId, systemCode), companyId, systemCode, name: null, parentId: null, kind: SYSTEM_KINDS[systemCode], active: true, version: 0,
    })))
  }
  return current
}
const brandsOf = (companyId: number) => brands.get(companyId) ?? []

/** The main category of a subcategory. */
export const findMockMainCategory = (companyId: number, id: string): string | null => categoriesOf(companyId).find((category) => category.id === id)?.parentId ?? null

/** Empties the memory (between tests). */
export function resetProductCategoriesMock(): void {
  categories.clear()
  brands.clear()
}

/** What the search of items compares: "Tecnología › Portátiles" and the brand. */
export const classificationTexts = (companyId: number, item: { categoryId: string | null; brandId: string | null }): string[] => [
  ...categoriesOf(companyId).filter(({ id }) => id === item.categoryId).map((category) => categoryPath(category, categoriesOf(companyId))),
  ...brandsOf(companyId).filter(({ id }) => id === item.brandId).map(({ name }) => name),
]

type Classified = { categoryId?: string; brandId?: string }

/** Problems of an item with its category and its brand, as `[field, message]`. An inactive one it already had is kept. */
export function classificationProblems(companyId: number, type: ProductType, item: Classified, current?: Classified): [string, string][] {
  const category = categoriesOf(companyId).find(({ id }) => id === item.categoryId)
  const brand = brandsOf(companyId).find(({ id }) => id === item.brandId)
  const problems: [string, string][] = []
  if (item.categoryId) {
    if (!category) problems.push(['categoryId', server('categoryNotFound')])
    else if (!acceptsType(category.kind, type)) problems.push(['categoryId', server('categoryTypeMismatch')])
    else if (!category.active && current?.categoryId !== category.id) problems.push(['categoryId', server('categoryInactive')])
  }
  if (item.brandId) {
    if (!brand) problems.push(['brandId', server('brandNotFound')])
    else if (!brand.active && current?.brandId !== brand.id) problems.push(['brandId', server('brandInactive')])
  }
  return problems
}

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

type CategoryBody = { name?: string; parentId?: string; kind: CategoryKind; active?: boolean; version?: number }

function categoryProblems(companyId: number, body: CategoryBody, current?: ProductCategory): string[] {
  const all = categoriesOf(companyId)
  const parentId = body.parentId ?? null
  const parent = all.find(({ id }) => id === parentId)
  const nameOf = (category: Pick<ProductCategory, 'name' | 'systemCode'>) =>
    normalizeText(category.name ?? (category.systemCode ? SYSTEM_CATEGORY_LABELS[category.systemCode] : ''))
  const errors: string[] = []
  if (parentId !== null) {
    if (!parent) errors.push(`parentId: ${server('categoryNotFound')}`)
    else if (parent.parentId !== null || parent.id === current?.id) errors.push(`parentId: ${server('categoryParentIsSubcategory')}`)
    else if (body.active !== false && !parent.active) errors.push(`parentId: ${server('categoryParentInactive')}`)
    else if (parent.kind !== 'BOTH' && parent.kind !== body.kind) errors.push(`kind: ${server('categoryParentKind')}`)
  }
  const name = nameOf({ name: body.name ?? null, systemCode: current?.systemCode ?? null })
  if (!name) errors.push('name: Es obligatorio')
  else if (all.some((category) => category.id !== current?.id && category.parentId === parentId && nameOf(category) === name)) errors.push(`name: ${server('categoryNameTaken')}`)
  return errors
}

const brandProblems = (companyId: number, name: string, current?: ProductBrand) =>
  (brandsOf(companyId).some((brand) => brand.id !== current?.id && normalizeText(brand.name) === normalizeText(name)) ? [`name: ${server('brandNameTaken')}`] : [])

export function createProductCategoriesHandlers(latencyMs: number) {
  const categoriesPath = `${apiBaseUrl}/companies/:companyId/product-categories`
  const brandsPath = `${apiBaseUrl}/companies/:companyId/product-brands`
  return [
    http.get(categoriesPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      return typeof companyId === 'number' ? respondWith(200, true, 'Categorías obtenidas', categoriesOf(companyId)) : companyId
    }),
    http.post(categoriesPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as CategoryBody
      const errors = categoryProblems(companyId, body)
      if (errors.length > 0) return invalidResponse(errors)
      const created: ProductCategory = {
        id: crypto.randomUUID(), companyId, systemCode: null, name: body.name ?? null, parentId: body.parentId ?? null, kind: body.kind, active: true, version: 0,
      }
      categories.set(companyId, [...categoriesOf(companyId), created])
      return respondWith(201, true, 'Categoría registrada', created)
    }),
    http.put(`${categoriesPath}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as CategoryBody
      const current = categoriesOf(companyId).find(({ id }) => id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      if (body.version !== current.version) return maskedConflict()
      const errors = categoryProblems(companyId, body, current)
      if (errors.length > 0) return invalidResponse(errors)
      const updated: ProductCategory = {
        ...current, name: body.name ?? null, parentId: body.parentId ?? null, kind: body.kind, active: body.active === true, version: current.version + 1,
      }
      categories.set(companyId, categoriesOf(companyId).map((category) => {
        if (category === current) return updated
        return category.parentId === current.id && category.active && !updated.active ? { ...category, active: false, version: category.version + 1 } : category
      }))
      return respondWith(200, true, 'Categoría actualizada', updated)
    }),
    http.get(brandsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      return typeof companyId === 'number' ? respondWith(200, true, 'Marcas obtenidas', brandsOf(companyId)) : companyId
    }),
    http.post(brandsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { name } = await request.json() as { name: string }
      const errors = brandProblems(companyId, name)
      if (errors.length > 0) return invalidResponse(errors)
      const created: ProductBrand = { id: crypto.randomUUID(), companyId, name, active: true, version: 0 }
      brands.set(companyId, [...brandsOf(companyId), created])
      return respondWith(201, true, 'Marca registrada', created)
    }),
    http.put(`${brandsPath}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { name, active, version } = await request.json() as Pick<ProductBrand, 'name' | 'active' | 'version'>
      const current = brandsOf(companyId).find(({ id }) => id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      if (version !== current.version) return maskedConflict()
      const errors = brandProblems(companyId, name, current)
      if (errors.length > 0) return invalidResponse(errors)
      const updated: ProductBrand = { ...current, name, active, version: version + 1 }
      brands.set(companyId, brandsOf(companyId).map((brand) => (brand === current ? updated : brand)))
      return respondWith(200, true, 'Marca actualizada', updated)
    }),
  ]
}
