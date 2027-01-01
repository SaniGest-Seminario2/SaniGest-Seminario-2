import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { language, translator } from '@/shared/i18n'
import { Actions, Alert, Button, CheckboxField, Modal, SelectField, TextField } from '@/components/ui'
import { useCreateProductCategoryMutation, useUpdateProductCategoryMutation } from '@/apis/products/productCategoriesApi'
import { categoryName, sortCategories, subcategoriesOf } from '@/services/products/categories'
import { CLASSIFICATION_NAME_MAX } from '@/services/products/importClassification'
import { CATEGORY_KIND_LABELS, CATEGORY_KINDS, type CategoryKind, type ProductCategory } from '@/types/products'
import styles from './CategoryModal.module.css'

const t = translator('products')
const common = translator('common')

type Props = {
  companyId: number
  categories: readonly ProductCategory[]
  /** Without it, a new one. */
  category?: ProductCategory
  onClose: () => void
  onSaved: (category: ProductCategory) => void
}

export function CategoryModal({ companyId, categories, category, onClose, onSaved }: Props) {
  const [name, setName] = useState(category ? categoryName(category) : '')
  const [parentId, setParentId] = useState(category?.parentId ?? '')
  const [ownKind, setOwnKind] = useState<CategoryKind>(category?.kind ?? 'PRODUCT')
  const [active, setActive] = useState(category?.active ?? true)
  const [checked, setChecked] = useState(false)
  const [create, creation] = useCreateProductCategoryMutation()
  const [update, change] = useUpdateProductCategoryMutation()
  const { isLoading, error } = category ? change : creation
  const fields = isApiError(error) ? error.fieldErrors : {}

  const subcategories = category ? subcategoriesOf(category.id, categories) : []
  const activeSubcategories = subcategories.filter((subcategory) => subcategory.active).map(categoryName)
  const parent = categories.find(({ id }) => id === parentId)
  // A subcategory fits in its category: only one that is for everything leaves something to choose.
  const kindLocked = parent !== undefined && parent.kind !== 'BOTH'
  const kind = kindLocked ? parent.kind : ownKind
  const parents = sortCategories(categories).filter((candidate) => candidate.parentId === null && candidate.id !== category?.id
    && (candidate.active || candidate.id === category?.parentId))

  async function submit() {
    setChecked(true)
    const typedName = name.trim()
    if (!typedName) return
    // The system's name is translated: while it is not changed, it stays without one of its own.
    const ownName = category?.name === null && typedName === categoryName(category) ? '' : typedName
    const { data } = category
      ? await update({ companyId, id: category.id, body: { name: ownName, parentId, kind, active, version: category.version } })
      : await create({ companyId, body: { name: typedName, parentId, kind } })
    if (data) onSaved(data)
  }

  return (
    <Modal open title={category ? t('editCategory') : t('newCategory')} onClose={onClose} busy={isLoading}>
      <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error, { 409: t('classificationChanged') })}</Alert>}
        <TextField label={t('name')} required autoComplete="off" maxLength={CLASSIFICATION_NAME_MAX} placeholder={t('categoryExample')} value={name}
          error={checked && name.trim() === '' ? REQUIRED : fields.name} onChange={(event) => setName(event.target.value)} />
        <SelectField label={t('parentCategory')} value={parentId} disabled={subcategories.length > 0} hint={subcategories.length > 0 ? t('parentLocked') : undefined}
          options={[{ value: '', label: t('noParent') }, ...parents.map((candidate) => ({ value: candidate.id, label: categoryName(candidate) }))]}
          error={fields.parentId} onChange={(event) => setParentId(event.target.value)} />
        <SelectField label={t('categoryKind')} required value={kind} disabled={kindLocked} hint={kindLocked ? t('kindLocked') : undefined}
          options={CATEGORY_KINDS.map((value) => ({ value, label: CATEGORY_KIND_LABELS[value] }))}
          error={fields.kind} onChange={(event) => setOwnKind(event.target.value as CategoryKind)} />
        {category && (
          <>
            <CheckboxField label={t('categoryActive')} hint={t('activeHint')} checked={active} error={fields.active}
              onChange={(event) => setActive(event.target.checked)} />
            {category.active && !active && activeSubcategories.length > 0 && (
              <Alert>{t('alsoDeactivated', { names: new Intl.ListFormat(language).format(activeSubcategories) })}</Alert>
            )}
          </>
        )}
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading} loadingText={common('saving')}>{t('saveCategory')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
