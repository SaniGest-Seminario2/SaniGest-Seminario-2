import { useState } from 'react'
import { ProductPicker } from '@/components/products/ProductPicker'
import { Actions, Button, formStyles as form, Modal, SelectField, TextField } from '@/components/ui'
import { parseItem, PRICE_KINDS, toItemDraft, type PriceKind, type PriceListItemDraft, type Problems } from '@/schemas/priceLists'
import { categoryPath, sortCategories } from '@/services/products/categories'
import { translator } from '@/shared/i18n'
import type { PriceListItem } from '@/types/priceLists'
import { PRODUCT_TYPES, type ProductCategory } from '@/types/products'

const t = translator('products')
const common = translator('common')

const TARGET_OPTIONS = [{ value: 'PRODUCT', label: t('oneItem') }, { value: 'CATEGORY', label: t('wholeCategory') }]
const KIND_OPTIONS = PRICE_KINDS.map((value) => ({ value, label: t(`priceKind_${value}`) }))

type Props = {
  companyId: number
  categories: readonly ProductCategory[]
  /** Without it, a new one. */
  item?: PriceListItem
  /** The rest of the prices of the list. */
  others: readonly PriceListItem[]
  onClose: () => void
  onSaved: (item: PriceListItem) => void
}

/** A price of a list. It is not saved until the list is. */
export function PriceListItemModal({ companyId, categories, item, others, onClose, onSaved }: Props) {
  const [draft, setDraft] = useState(() => toItemDraft(item))
  const [problems, setProblems] = useState<Problems>({})
  const change = (changes: Partial<PriceListItemDraft>) => { setProblems({}); setDraft((current) => ({ ...current, ...changes })) }

  function submit() {
    const result = parseItem(draft, others)
    if ('problems' in result) setProblems(result.problems)
    else onSaved(result.item)
  }

  return (
    <Modal open title={item ? t('editPrice') : t('newPrice')} onClose={onClose}>
      <form noValidate className={form.sections} onSubmit={(event) => { event.preventDefault(); submit() }}>
        <div className={form.grid}>
          <SelectField label={t('priceFor')} options={TARGET_OPTIONS} value={draft.target}
            onChange={(event) => change({ target: event.target.value as PriceListItemDraft['target'] })} />
          {draft.target === 'PRODUCT' ? (
            <ProductPicker companyId={companyId} types={PRODUCT_TYPES} withParents label={t('item')} currentName={item?.productName ?? null}
              value={draft.productId} error={problems.productId} onChange={(productId, product) => change({ productId, productName: product?.name ?? null })} />
          ) : (
            <SelectField label={common('category')} required value={draft.categoryId} error={problems.categoryId}
              options={[{ value: '', label: t('chooseCategory') }, ...sortCategories(categories).map((category) => ({ value: category.id, label: categoryPath(category, categories) }))]}
              onChange={(event) => change({ categoryId: event.target.value })} />
          )}
          <SelectField label={t('priceKind')} options={KIND_OPTIONS} value={draft.kind} onChange={(event) => change({ kind: event.target.value as PriceKind })} />
          <TextField label={draft.kind === 'FIXED' ? t('fixedPrice') : t('percentage')} required inputMode="decimal" autoComplete="off"
            hint={draft.kind === 'FIXED' ? t('fixedPriceHint') : t('percentageHint')} value={draft.amount} error={problems.amount}
            onChange={(event) => change({ amount: event.target.value })} />
          <TextField label={t('fromQuantity')} inputMode="decimal" autoComplete="off" hint={t('fromQuantityHint')} value={draft.minQuantity}
            error={problems.minQuantity} onChange={(event) => change({ minQuantity: event.target.value })} />
        </div>
        <Actions>
          <Button variant="secondary" onClick={onClose}>{common('cancel')}</Button>
          <Button type="submit">{t('usePrice')}</Button>
        </Actions>
      </form>
    </Modal>
  )
}
