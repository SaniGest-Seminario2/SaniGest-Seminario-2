import { useState } from 'react'
import { BrandModal } from '@/components/products/BrandModal'
import { CategoryModal } from '@/components/products/CategoryModal'
import { ProductsGuard } from '@/components/products/ProductsGuard'
import { Alert, BackLink, Badge, Button, DataTable, PageHeader, type Column } from '@/components/ui'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { categoryName, categoryPath, sortBrands, sortCategories } from '@/services/products/categories'
import { translator } from '@/shared/i18n'
import { CATEGORY_KIND_LABELS, type ProductBrand, type ProductCategory } from '@/types/products'
import styles from './CategoriesPage.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

const statusBadge = ({ active }: { active: boolean }) => (
  <Badge tone={active ? 'success' : 'neutral'}>{active ? t('categoryActive') : t('categoryInactive')}</Badge>
)
const BRAND_COLUMNS: readonly Column<ProductBrand>[] = [
  { key: 'name', header: t('brand'), render: (brand) => brand.name },
  { key: 'status', header: doc('status'), render: statusBadge },
]

type Editing = { category: ProductCategory | 'NEW' } | { brand: ProductBrand | 'NEW' } | null

export function CategoriesRoute() {
  return <ProductsGuard need="read"><CategoriesPage /></ProductsGuard>
}

/** How the company classifies its items: categories with their subcategories, and brands. */
function CategoriesPage() {
  const companyId = useActiveCompanyId() as number
  const { canUpdate } = useProductsAccess()
  const { categories, brands, isLoading, error, refetch } = useProductCatalog(companyId)
  /** As it was on opening: if someone else changes it, the server gives notice. */
  const [editing, setEditing] = useState<Editing>(null)
  const [saved, setSaved] = useState<string | null>(null)
  const openEditor = (next: Editing) => { setSaved(null); setEditing(next) }
  const close = () => setEditing(null)
  const finish = (name: string) => { setEditing(null); setSaved(name) }
  const ready = !error && !isLoading
  const columns: readonly Column<ProductCategory>[] = [
    { key: 'name', header: common('category'), render: (category) => categoryPath(category, categories) },
    { key: 'kind', header: t('categoryKind'), render: (category) => CATEGORY_KIND_LABELS[category.kind] },
    { key: 'status', header: doc('status'), render: statusBadge },
  ]

  return (
    <>
      <BackLink to="/products" />
      <PageHeader title={t('categoriesAndBrands')} description={t('categoriesDescription')} />
      {saved && <Alert variant="success">{t('classificationSaved', { name: saved })}</Alert>}
      <section className={styles.section}>
        <div className={styles.heading}>
          <h2>{t('categories')}</h2>
          {canUpdate && <Button onClick={() => openEditor({ category: 'NEW' })} disabled={!ready}>{t('addCategory')}</Button>}
        </div>
        <DataTable caption={t('categories')} columns={columns} rows={ready ? sortCategories(categories) : undefined} rowKey={(category) => category.id}
          loading={isLoading} error={error} onRetry={refetch}
          actions={canUpdate ? (category) => (
            <Button variant="link" onClick={() => openEditor({ category })} aria-label={t('editNamed', { name: categoryPath(category, categories) })}>{common('edit')}</Button>
          ) : undefined} />
      </section>
      {ready && (
        <section className={styles.section}>
          <div className={styles.heading}>
            <h2>{t('brands')}</h2>
            {canUpdate && <Button onClick={() => openEditor({ brand: 'NEW' })}>{t('addBrand')}</Button>}
          </div>
          {brands.length === 0 ? <p>{t('noBrands')}</p> : (
            <DataTable caption={t('brands')} columns={BRAND_COLUMNS} rows={sortBrands(brands)} rowKey={(brand) => brand.id}
              actions={canUpdate ? (brand) => (
                <Button variant="link" onClick={() => openEditor({ brand })} aria-label={t('editNamed', { name: brand.name })}>{common('edit')}</Button>
              ) : undefined} />
          )}
        </section>
      )}
      {editing && 'category' in editing && (
        <CategoryModal companyId={companyId} categories={categories} category={editing.category === 'NEW' ? undefined : editing.category}
          onClose={close} onSaved={(category) => finish(categoryName(category))} />
      )}
      {editing && 'brand' in editing && (
        <BrandModal companyId={companyId} brand={editing.brand === 'NEW' ? undefined : editing.brand} onClose={close} onSaved={(brand) => finish(brand.name)} />
      )}
    </>
  )
}
