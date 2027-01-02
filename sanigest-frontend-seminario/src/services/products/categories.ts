import { locale, translator } from '@/shared/i18n'
import type { SelectOption } from '@/shared/lib/uiTypes'
import { SYSTEM_CATEGORY_LABELS, type CategoryKind, type ProductBrand, type ProductCategory, type ProductType } from '@/types/products'

const t = translator('products')
const byName = new Intl.Collator(locale, { sensitivity: 'base', numeric: true })

/** What the company's items are classified with. */
export type ProductCatalog = { categories: readonly ProductCategory[]; brands: readonly ProductBrand[] }

/** One of the system that was not renamed is shown in the user's language. */
export const categoryName = ({ name, systemCode }: Pick<ProductCategory, 'name' | 'systemCode'>) =>
  name ?? (systemCode === null ? '' : SYSTEM_CATEGORY_LABELS[systemCode])

/** "Tecnología › Portátiles": a subcategory's name may be repeated in another category. */
export function categoryPath(category: ProductCategory, all: readonly ProductCategory[]): string {
  const parent = all.find(({ id }) => id === category.parentId)
  return parent ? t('categoryPath', { parent: categoryName(parent), name: categoryName(category) }) : categoryName(category)
}

export const acceptsType = (kind: CategoryKind, type: ProductType) => kind === 'BOTH' || kind === type

export const subcategoriesOf = (id: string, all: readonly ProductCategory[]) => sortByName(all.filter(({ parentId }) => parentId === id))
const sortByName = (categories: readonly ProductCategory[]) =>
  [...categories].sort((left, right) => byName.compare(categoryName(left), categoryName(right)))

/** Each main category followed by its subcategories. */
export const sortCategories = (all: readonly ProductCategory[]): ProductCategory[] =>
  sortByName(all.filter(({ parentId }) => parentId === null)).flatMap((category) => [category, ...subcategoriesOf(category.id, all)])

export const sortBrands = (brands: readonly ProductBrand[]) => [...brands].sort((left, right) => byName.compare(left.name, right.name))

const toOption = (id: string, name: string, active: boolean): SelectOption => ({ value: id, label: active ? name : t('inactiveOption', { name }) })

/** The active ones of the type, and the one the item already has even if it is no longer active. */
export const categoryOptions = (all: readonly ProductCategory[], type: ProductType, currentId: string): SelectOption[] =>
  sortCategories(all).filter(({ id, active, kind }) => id === currentId || (active && acceptsType(kind, type)))
    .map((category) => toOption(category.id, categoryPath(category, all), category.active))

export const brandOptions = (brands: readonly ProductBrand[], currentId: string): SelectOption[] =>
  sortBrands(brands).filter(({ id, active }) => id === currentId || active).map(({ id, name, active }) => toOption(id, name, active))
