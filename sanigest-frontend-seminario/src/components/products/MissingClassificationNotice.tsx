import { useState } from 'react'
import { useCreateProductBrandMutation, useCreateProductCategoryMutation } from '@/apis/products/productCategoriesApi'
import { Alert, Button } from '@/components/ui'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { isSameName, type MissingClassification } from '@/services/products/importClassification'
import { language, translator } from '@/shared/i18n'

const t = translator('products')

type Props = {
  companyId: number
  missing: MissingClassification
  /** Without `PRODUCTS_UPDATE` it only says what is missing. */
  canCreate: boolean
  /** With the problem that stopped it, if there was one: what came before it is already created. */
  onFinished: (problem: string | null) => Promise<void>
}

const listNames = (names: readonly string[]) => new Intl.ListFormat(language).format(names)
const problemText = (error: unknown) => (isApiError(error) ? Object.values(error.fieldErrors)[0] : undefined) ?? getErrorMessage(error)

/** Categories and brands a file names and the company does not have, and the button that creates them. */
export function MissingClassificationNotice({ companyId, missing: { categories, subcategories, brands }, canCreate, onFinished }: Props) {
  const [createCategory] = useCreateProductCategoryMutation()
  const [createBrand] = useCreateProductBrandMutation()
  const [creating, setCreating] = useState(false)
  if (categories.length + subcategories.length + brands.length === 0) return null

  async function createAll() {
    setCreating(true)
    let problem: string | null = null
    try {
      const created = []
      for (const { name, kind } of categories) created.push(await createCategory({ companyId, body: { name, kind, parentId: '' } }).unwrap())
      for (const { name, kind, parentId, parentName } of subcategories) {
        const parent = parentId ?? created.find((category) => isSameName(category.name ?? '', parentName))?.id ?? ''
        await createCategory({ companyId, body: { name, kind, parentId: parent } }).unwrap()
      }
      for (const name of brands) await createBrand({ companyId, body: { name } }).unwrap()
    } catch (error) {
      problem = problemText(error)
    }
    await onFinished(problem)
    setCreating(false)
  }

  return (
    <Alert title={t('missingTitle')}>
      {categories.length > 0 && <p>{t('missingCategories', { names: listNames(categories.map(({ name }) => name)) })}</p>}
      {subcategories.length > 0 && (
        <p>{t('missingSubcategories', { names: listNames(subcategories.map(({ name, parentName }) => t('categoryPath', { parent: parentName, name }))) })}</p>
      )}
      {brands.length > 0 && <p>{t('missingBrands', { names: listNames(brands) })}</p>}
      {canCreate
        ? <Button variant="secondary" loading={creating} loadingText={t('creatingMissing')} onClick={() => void createAll()}>{t('createMissing')}</Button>
        : <p>{t('cannotCreateMissing')}</p>}
    </Alert>
  )
}
