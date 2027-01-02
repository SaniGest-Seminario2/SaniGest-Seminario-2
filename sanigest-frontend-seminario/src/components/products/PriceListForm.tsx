import { useState } from 'react'
import { useNavigate } from 'react-router'
import { useCreatePriceListMutation, useUpdatePriceListMutation } from '@/apis/products/priceListsApi'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { PriceListItemModal } from '@/components/products/PriceListItemModal'
import { Alert, Button, CheckboxField, DataTable, formStyles as form, LinkButton, Panel, TextField, type Column } from '@/components/ui'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { useProductCatalog } from '@/hooks/products/useProductCatalog'
import { priceListProblems, type Problems } from '@/schemas/priceLists'
import {
  describePrice, EMPTY_PRICE_LIST, PRICE_LIST_ITEMS_MAX, PRICE_LIST_NAME_MAX, priceListItemKey, toPriceListDraft, toPriceListInput, type PriceListDraft,
} from '@/services/products/priceLists'
import { translator } from '@/shared/i18n'
import { formatQuantity } from '@/shared/lib/quantity'
import { LEAVE_CONFIRMED } from '@/shared/lib/unsavedChanges'
import { CATEGORY_LABELS, type CustomerCategory } from '@/types/customers'
import type { PriceList, PriceListItem } from '@/types/priceLists'
import styles from './PriceListForm.module.css'

const t = translator('products')
const common = translator('common')

const CUSTOMER_CATEGORIES = Object.keys(CATEGORY_LABELS) as CustomerCategory[]
const LISTS = '/products/price-lists'

/** A price list and its prices. Whoever cannot change the products only reads it. */
export function PriceListForm({ companyId, list }: { companyId: number; list?: PriceList }) {
  const navigate = useNavigate()
  const { canUpdate } = useProductsAccess()
  const catalog = useProductCatalog(companyId)
  const [create] = useCreatePriceListMutation()
  const [update] = useUpdatePriceListMutation()
  const [draft, setDraft] = useState<PriceListDraft>(() => (list ? toPriceListDraft(list) : EMPTY_PRICE_LIST))
  const [dirty, setDirty] = useState(false)
  const [checked, setChecked] = useState(false)
  const [rejected, setRejected] = useState<Problems>({})
  const [notice, setNotice] = useState<string | null>(null)
  const [editing, setEditing] = useState<PriceListItem | 'NEW' | null>(null)
  const problems: Problems = { ...(checked && priceListProblems(draft)), ...rejected }

  /** What the server rejected is by position: it is no longer valid once something changes. */
  function change(changes: Partial<PriceListDraft>) {
    setDirty(true)
    setRejected({})
    setNotice(null)
    setDraft((current) => ({ ...current, ...changes }))
  }

  function saveItem(item: PriceListItem) {
    change({ items: editing === 'NEW' ? [...draft.items, item] : draft.items.map((current) => (current === editing ? item : current)) })
    setEditing(null)
  }

  const [submit, saving] = useSingleSubmit(async () => {
    setChecked(true)
    setNotice(null)
    if (Object.keys(priceListProblems(draft)).length > 0) return
    const body = toPriceListInput(draft)
    try {
      await (list ? update({ companyId, id: list.id, body: { ...body, version: list.version } }) : create({ companyId, body })).unwrap()
    } catch (error) {
      if (isUncertainWrite(error)) return setNotice(t('priceListUncertain'))
      const fields = isApiError(error) ? error.fieldErrors : {}
      setRejected(fields)
      if (Object.keys(fields).length === 0) setNotice(getErrorMessage(error, { 409: t('priceListConflict') }))
      return
    }
    void navigate(LISTS, { replace: true, state: { ...LEAVE_CONFIRMED, saved: true } })
  })

  const problemsUnder = (prefix: string) => Object.entries(problems).filter(([field]) => field.startsWith(prefix)).map(([, text]) => text)
  const columns: readonly Column<PriceListItem>[] = [
    {
      key: 'target', header: t('priceFor'),
      render: (item) => {
        const errors = problemsUnder(`items[${draft.items.indexOf(item)}].`)
        return (
          <>
            {item.productId ? item.productName : t('categoryNamed', { name: catalog.pathOf(item.categoryId ?? '') ?? '…' })}
            {item.productSku && <><br /><small>{item.productSku}</small></>}
            {errors.length > 0 && <p className={styles.error} role="alert">{errors.join(' ')}</p>}
          </>
        )
      },
    },
    { key: 'minQuantity', header: t('fromQuantity'), align: 'end', render: (item) => (item.minQuantity ? formatQuantity(item.minQuantity) : t('anyQuantity')) },
    { key: 'price', header: t('price'), align: 'end', render: describePrice },
  ]
  const disabled = saving || !canUpdate

  return (
    <Panel className={form.panel}>
      {notice && <Alert variant="error">{notice}</Alert>}
      <form className={form.sections} noValidate onSubmit={(event) => { event.preventDefault(); void submit(undefined) }}>
        <div>
          <h2>{list ? list.name : t('newPriceList')}</h2>
          <p className={form.intro}>{t('priceListIntro')}</p>
        </div>

        <h3>{t('generalInfo')}</h3>
        <div className={form.grid}>
          <div className={form.wide}>
            <TextField label={t('name')} required autoComplete="off" maxLength={PRICE_LIST_NAME_MAX} placeholder={t('priceListExample')} value={draft.name}
              disabled={disabled} error={problems.name} onChange={(event) => change({ name: event.target.value })} />
          </div>
          <TextField label={t('validFrom')} type="date" value={draft.validFrom} disabled={disabled} hint={t('validityHint')} error={problems.validFrom}
            onChange={(event) => change({ validFrom: event.target.value })} />
          <TextField label={t('validTo')} type="date" value={draft.validTo} disabled={disabled} error={problems.validTo}
            onChange={(event) => change({ validTo: event.target.value })} />
          <div className={form.wide}>
            <CheckboxField label={t('priceListActive')} checked={draft.active} disabled={disabled} onChange={(event) => change({ active: event.target.checked })} />
          </div>
        </div>

        <h3>{t('customersWithList')}</h3>
        <div className={styles.categories} role="group" aria-label={t('customersWithList')}>
          <p>{t('customersWithListHint')}</p>
          {CUSTOMER_CATEGORIES.map((category) => (
            <CheckboxField key={category} label={CATEGORY_LABELS[category]} checked={draft.customerCategories.includes(category)} disabled={disabled}
              error={problems[`customerCategories[${draft.customerCategories.indexOf(category)}]`]}
              onChange={(event) => change({
                customerCategories: event.target.checked ? [...draft.customerCategories, category] : draft.customerCategories.filter((other) => other !== category),
              })} />
          ))}
          {list && <p>{t('assignedCustomers', { count: list.customerCount })}</p>}
        </div>

        <h3>{t('prices')}</h3>
        <div className={styles.prices}>
          <p>{t('pricesHint')}</p>
          <DataTable caption={t('prices')} columns={columns} rows={draft.items} rowKey={priceListItemKey} emptyState={<p>{t('noPrices')}</p>}
            actions={canUpdate ? (item) => (
              <>
                <Button variant="link" disabled={saving} onClick={() => setEditing(item)}>{common('edit')}</Button>{' '}
                <Button variant="link" disabled={saving} onClick={() => change({ items: draft.items.filter((other) => other !== item) })}>{common('delete')}</Button>
              </>
            ) : undefined} />
          {problems.items && <p className={styles.error} role="alert">{problems.items}</p>}
          {canUpdate && (
            <Button variant="secondary" disabled={saving || !catalog.isReady || draft.items.length >= PRICE_LIST_ITEMS_MAX} onClick={() => setEditing('NEW')}>{t('addPrice')}</Button>
          )}{' '}
          {canUpdate && list && <LinkButton to={`${LISTS}/${list.id}/import`}>{t('importPrices')}</LinkButton>}
        </div>

        <div className={form.actions}>
          <Button variant="secondary" disabled={saving} onClick={() => void navigate(LISTS)}>{canUpdate ? common('cancel') : common('back')}</Button>
          {canUpdate && <Button type="submit" loading={saving} loadingText={common('saving')}>{t('savePriceList')}</Button>}
        </div>
      </form>
      {editing && (
        <PriceListItemModal companyId={companyId} categories={catalog.categories} item={editing === 'NEW' ? undefined : editing}
          others={draft.items.filter((item) => item !== editing)} onClose={() => setEditing(null)} onSaved={saveItem} />
      )}
      <UnsavedChangesDialog when={dirty} />
    </Panel>
  )
}
