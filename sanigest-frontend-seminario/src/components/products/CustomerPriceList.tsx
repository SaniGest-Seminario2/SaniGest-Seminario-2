import { useState } from 'react'
import { useAssignPriceListMutation, useGetPriceListsQuery } from '@/apis/products/priceListsApi'
import { RecordField } from '@/components/common/RecordTabs'
import { Actions, Alert, Button, Modal, SelectField } from '@/components/ui'
import { getErrorMessage } from '@/errors/apiError'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import type { CustomerCategory } from '@/types/customers'

const t = translator('products')
const common = translator('common')

type Props = { companyId: number; customerId: string; category: CustomerCategory }

/** The price list of a customer: their own one or, without it, the one of their category. It is only drawn with `PRODUCTS_READ`. */
export function CustomerPriceList({ companyId, customerId, category }: Props) {
  const { canRead, canUpdate } = useProductsAccess()
  const all = useGetPriceListsQuery({ companyId }, { skip: !canRead, refetchOnMountOrArgChange: true })
  const assigned = useGetPriceListsQuery({ companyId, customerId }, { skip: !canRead, refetchOnMountOrArgChange: true })
  const [chosen, setChosen] = useState<string | null>(null)
  const [assign, { isLoading, error }] = useAssignPriceListMutation()
  if (!canRead) return null

  const own = assigned.data?.at(0)
  const ofCategory = all.data?.find((list) => list.active && list.customerCategories.includes(category))
  const ready = all.data !== undefined && assigned.data !== undefined
  const value = ready ? own?.name ?? (ofCategory ? t('listOfCategory', { name: ofCategory.name }) : t('noPriceList'))
    : all.isError || assigned.isError ? t('priceListsUnavailable') : common('loading')

  async function save() {
    const { error: failure } = await assign({ companyId, customerId, priceListId: chosen || null })
    if (!failure) setChosen(null)
  }

  return (
    <>
      <RecordField label={t('priceList')} value={(
        <>
          {value}
          {canUpdate && ready && (all.data ?? []).length > 0 && <>{' '}<Button variant="link" aria-label={t('changePriceList')} onClick={() => setChosen(own?.id ?? '')}>{t('change')}</Button></>}
        </>
      )} />
      {chosen !== null && (
        <Modal open title={t('changePriceList')} onClose={() => setChosen(null)} busy={isLoading}>
          <form noValidate onSubmit={(event) => { event.preventDefault(); void save() }}>
            {error && <Alert variant="error">{getErrorMessage(error)}</Alert>}
            <SelectField label={t('priceList')} value={chosen} disabled={isLoading} hint={t('customerListHint')}
              options={[{ value: '', label: t('listOfTheirCategory') }, ...(all.data ?? []).filter((list) => list.active || list.id === own?.id).map((list) => ({ value: list.id, label: list.name }))]}
              onChange={(event) => setChosen(event.target.value)} />
            <Actions>
              <Button variant="secondary" disabled={isLoading} onClick={() => setChosen(null)}>{common('cancel')}</Button>
              <Button type="submit" loading={isLoading} loadingText={common('saving')}>{common('save')}</Button>
            </Actions>
          </form>
        </Modal>
      )}
    </>
  )
}
