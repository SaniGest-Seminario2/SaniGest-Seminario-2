import { optionNames } from '@/services/data-import/importColumns'
import { maxLengthMessage } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import type { CategoryKind, ProductType } from '@/types/products'
import { acceptsType, type ProductCatalog } from './categories'

const t = translator('products')

/** Limit of `SaveCategoryCommand` and `SaveBrandCommand`. */
export const CLASSIFICATION_NAME_MAX = 100
export const NOT_REGISTERED = t('notRegistered')
export const SUBCATEGORY_NEEDS_CATEGORY = t('subcategoryNeedsCategory')

/** How a file says where an item goes: with names, in any language for the system's categories. */
export type ClassificationField = 'category' | 'subcategory' | 'brand'
type ClassificationNames = Readonly<Record<ClassificationField, string>>
type Classification = { categoryId: string; brandId: string; errors: Partial<Record<ClassificationField, string>> }

/** What the file names and the company does not have yet. `parentId` is `null` if its category is missing too. */
export type MissingClassification = {
  categories: { name: string; kind: CategoryKind }[]
  subcategories: { name: string; kind: CategoryKind; parentName: string; parentId: string | null }[]
  brands: string[]
}

const SYSTEM_NAMES = optionNames('products', 'category')

/** Without accents, case or extra spaces, like the server. */
const nameKey = (name: string) => name.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/\s+/g, ' ').trim()

function findCategory({ categories }: ProductCatalog, name: string, parentId: string | null) {
  const key = nameKey(name)
  return categories.find((category) => category.parentId === parentId
    && (category.name !== null ? [category.name] : category.systemCode === null ? [] : [category.systemCode, ...SYSTEM_NAMES[category.systemCode]])
      .some((candidate) => nameKey(candidate) === key))
}
const findBrand = ({ brands }: ProductCatalog, name: string) => brands.find((brand) => nameKey(brand.name) === nameKey(name))

const missingMessage = (name: string) => (name.length > CLASSIFICATION_NAME_MAX ? maxLengthMessage(CLASSIFICATION_NAME_MAX) : NOT_REGISTERED)

/** Names of a row → ids, or what is wrong with each one. Without a category, "Otros". `type`: `null` if the category may be for any. */
export function classify(names: ClassificationNames, type: ProductType | null, catalog: ProductCatalog): Classification {
  const result: Classification = { categoryId: '', brandId: '', errors: {} }
  const check = (field: 'category' | 'subcategory', found: ReturnType<typeof findCategory>) => {
    if (!found) result.errors[field] = missingMessage(names[field])
    else if (!found.active) result.errors[field] = t('categoryIsInactive')
    else if (type !== null && !acceptsType(found.kind, type)) result.errors[field] = t('typeMismatch')
    else result.categoryId = found.id
  }

  if (names.category) {
    const main = findCategory(catalog, names.category, null)
    check('category', main)
    if (names.subcategory && !(main && result.errors.category)) check('subcategory', main && findCategory(catalog, names.subcategory, main.id))
  } else if (names.subcategory) {
    result.errors.subcategory = SUBCATEGORY_NEEDS_CATEGORY
  } else {
    result.categoryId = catalog.categories.find(({ systemCode, active }) => systemCode === 'OTHER' && active)?.id ?? ''
  }

  if (names.brand) {
    const brand = findBrand(catalog, names.brand)
    if (!brand) result.errors.brand = missingMessage(names.brand)
    else if (!brand.active) result.errors.brand = t('brandIsInactive')
    else result.brandId = brand.id
  }
  return result
}

/** What has to be created so that every row finds its place: each thing once, for the types of item that use it. */
export function missingClassification(rows: readonly (ClassificationNames & { type: string })[], catalog: ProductCatalog): MissingClassification {
  const categories = new Map<string, MissingClassification['categories'][number]>()
  const subcategories = new Map<string, MissingClassification['subcategories'][number]>()
  const brands = new Map<string, string>()
  const add = <T extends { kind: CategoryKind }>(missing: Map<string, T>, key: string, entry: T) => {
    const previous = missing.get(key)
    if (!previous) missing.set(key, entry)
    else if (previous.kind !== entry.kind) missing.set(key, { ...previous, kind: 'BOTH' })
  }
  for (const row of rows) {
    const type: ProductType = row.type === 'SERVICE' ? 'SERVICE' : 'PRODUCT'
    const { errors } = classify(row, type, catalog)
    if (errors.category === NOT_REGISTERED) add(categories, nameKey(row.category), { name: row.category, kind: type })
    if (errors.subcategory === NOT_REGISTERED && (errors.category === undefined || errors.category === NOT_REGISTERED)) {
      // By id: the file may name the same category in two languages.
      const parentId = findCategory(catalog, row.category, null)?.id ?? null
      add(subcategories, JSON.stringify([parentId ?? nameKey(row.category), nameKey(row.subcategory)]), {
        name: row.subcategory, kind: type, parentName: row.category, parentId,
      })
    }
    if (errors.brand === NOT_REGISTERED && !brands.has(nameKey(row.brand))) brands.set(nameKey(row.brand), row.brand)
  }
  return { categories: [...categories.values()], subcategories: [...subcategories.values()], brands: [...brands.values()] }
}

/** The category created with this name, which a subcategory of the file is waiting for. */
export const isSameName = (left: string, right: string) => nameKey(left) === nameKey(right)
