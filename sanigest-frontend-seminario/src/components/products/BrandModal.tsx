import { useState } from 'react'
import { getErrorMessage, isApiError } from '@/errors/apiError'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, CheckboxField, Modal, TextField } from '@/components/ui'
import { useCreateProductBrandMutation, useUpdateProductBrandMutation } from '@/apis/products/productCategoriesApi'
import { CLASSIFICATION_NAME_MAX } from '@/services/products/importClassification'
import type { ProductBrand } from '@/types/products'
import styles from './CategoryModal.module.css'

const t = translator('products')
const common = translator('common')

type Props = {
  companyId: number
  /** Without it, a new one. */
  brand?: ProductBrand
  onClose: () => void
  onSaved: (brand: ProductBrand) => void
}

export function BrandModal({ companyId, brand, onClose, onSaved }: Props) {
  const [name, setName] = useState(brand?.name ?? '')
  const [active, setActive] = useState(brand?.active ?? true)
  const [checked, setChecked] = useState(false)
  const [create, creation] = useCreateProductBrandMutation()
  const [update, change] = useUpdateProductBrandMutation()
  const { isLoading, error } = brand ? change : creation
  const fields = isApiError(error) ? error.fieldErrors : {}

  async function submit() {
    setChecked(true)
    const typedName = name.trim()
    if (!typedName) return
    const { data } = brand
      ? await update({ companyId, id: brand.id, body: { name: typedName, active, version: brand.version } })
      : await create({ companyId, body: { name: typedName } })
    if (data) onSaved(data)
  }

  return (
    <Modal open title={brand ? t('editBrand') : t('newBrand')} onClose={onClose} busy={isLoading}>
      <form noValidate className={styles.form} onSubmit={(event) => { event.preventDefault(); void submit() }}>
        {error && Object.keys(fields).length === 0 && <Alert variant="error">{getErrorMessage(error, { 409: t('classificationChanged') })}</Alert>}
        <TextField label={t('name')} required autoComplete="off" maxLength={CLASSIFICATION_NAME_MAX} placeholder={t('brandExample')} value={name}
          error={checked && name.trim() === '' ? REQUIRED : fields.name} onChange={(event) => setName(event.target.value)} />
        {brand && (
          <CheckboxField label={t('categoryActive')} hint={t('activeHint')} checked={active} error={fields.active}
            onChange={(event) => setActive(event.target.checked)} />
        )}
        <Actions>
          <Button variant="secondary" onClick={onClose} disabled={isLoading}>{common('cancel')}</Button>
          <Button type="submit" loading={isLoading} loadingText={common('saving')}>{t('saveBrand')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
