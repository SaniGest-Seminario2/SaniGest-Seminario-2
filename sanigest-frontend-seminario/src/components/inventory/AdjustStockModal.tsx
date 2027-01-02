import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { LOTS_TO_CHOOSE, useGetStockLevelsQuery, useGetStockLotsQuery } from '@/apis/inventory/inventoryApi'
import type { StockLot } from '@/types/inventory'
import { LOT_MAX, lotWithDate } from '@/services/inventory/lots'
import { useWarehouses } from '@/hooks/warehouses/useWarehouses'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { StrongText } from '@/components/common/StrongText'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, Modal, SelectField, TextAreaField, TextField } from '@/components/ui'
import { AdjustSerialsForm } from './AdjustSerialsForm'
import { useAdjustStockMutation } from '@/apis/inventory/stockApi'
import { useLazyGetProductQuery } from '@/apis/products/productsApi'
import {
  ADJUSTMENT_NOTES_MAX, ADJUSTMENT_REASON_LABELS, ADJUSTMENT_REASONS, countedProblem, needsDifference, NOTES_REQUIRED,
  type AdjustmentReason, type AdjustStockRequest,
} from '@/services/inventory/stockAdjustments'
import type { ProductDetail } from '@/types/products'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

const TITLE = t('adjustStock')
const UNCERTAIN = t('adjustUncertain')
const REASON_OPTIONS = [
  { value: '', label: t('selectReason') }, ...ADJUSTMENT_REASONS.map((value) => ({ value, label: ADJUSTMENT_REASON_LABELS[value] })),
]

type Props = {
  open: boolean
  product: ProductDetail
  onClose: () => void
  /** After recording, with the number (`AJU-…`). */
  onAdjusted: (number: string) => void
}

/** Corrects a product's stock with what there really is. */
export function AdjustStockModal({ open, onClose, ...rest }: Props) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={TITLE} onClose={onClose} busy={busy}>
      {rest.product.tracking === 'SERIAL'
        ? <AdjustSerialsForm onClose={onClose} onBusy={setBusy} {...rest} />
        : <AdjustStockForm onClose={onClose} onBusy={setBusy} {...rest} />}
    </Modal>
  )
}

/** `choice`: {@link keyOf} one of the lots, or {@link OTHER_LOT}. */
type FormValues = { reason: AdjustmentReason | ''; counted: string; notes: string; choice: string; lot: string; expiresOn: string }
const OTHER_LOT = 'other'
const keyOf = ({ lot }: StockLot) => (lot === null ? 'none' : `=${lot}`)

function AdjustStockForm({ product, onClose, onAdjusted, onBusy }: Omit<Props, 'open'> & { onBusy: (busy: boolean) => void }) {
  const { companyId, id } = product
  const decimals = useQuantityDecimals(companyId)
  // The ones whoever is counting sees: they do not change on their own while typing; the server gives notice if they are already
  // different.
  const [total, setTotal] = useState(product.currentStock ?? '0')
  const { several, defaultId } = useWarehouses(companyId)
  const [chosen, setChosen] = useState('')
  const warehouseId = several ? chosen || defaultId : ''
  // After an adjustment, even a rejected one, it is read again.
  const level = useGetStockLevelsQuery(
    warehouseId ? { companyId, warehouseId, productId: id, allProducts: true } : skipToken, { refetchOnMountOrArgChange: true })
  const inWarehouse = level.isFetching ? undefined : level.currentData?.items[0]?.onHand
  const byLot = product.tracking === 'LOT'
  const lotsQuery = useGetStockLotsQuery(
    byLot ? { companyId, warehouseId, productId: id, size: LOTS_TO_CHOOSE } : skipToken, { refetchOnMountOrArgChange: true })
  const lots = lotsQuery.isFetching ? undefined : lotsQuery.currentData?.items
  const { register, handleSubmit, setError, setValue, control, formState: { errors } } = useForm<FormValues>({
    defaultValues: { reason: '', counted: '', notes: '', choice: '', lot: '', expiresOn: '' },
  })
  const [reason, choice] = useWatch({ control, name: ['reason', 'choice'] })
  const chosenLot = lots?.find((lot) => keyOf(lot) === choice)
  // The one to compare with: of the lot, of the warehouse or of the company.
  const expected = byLot ? (choice === OTHER_LOT ? '0' : chosenLot?.onHand) : warehouseId ? inWarehouse : total
  const query = byLot ? lotsQuery : level
  const [adjust] = useAdjustStockMutation()
  const [readProduct] = useLazyGetProductQuery()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<string | null>(null)

  async function sendAdjustment(body: AdjustStockRequest) {
    onBusy(true)
    setNotice(null)
    try {
      const { data, error } = await adjust({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
      if (data) {
        onAdjusted(data.number)
        onClose()
        return
      }
      idempotency.rejected()
      if (isUncertainWrite(error)) {
        setNotice(UNCERTAIN)
        return
      }
      const fields = Object.entries(isApiError(error) ? error.fieldErrors : {})
      for (const [field, message] of fields) {
        if (field === 'lines.0.countedStock') setError('counted', { message })
        else if (byLot && field === 'lines.0.lot') setError(choice === OTHER_LOT ? 'lot' : 'choice', { message })
        else if (byLot && field === 'lines.0.expiresOn') setError('expiresOn', { message })
        else if (field === 'notes' || field === 'reason') setError(field, { message })
        else setNotice(message)
      }
      if (fields.length === 0) setNotice(getErrorMessage(error))
      const fresh = await readProduct({ companyId, id })
      if (fresh.data?.currentStock) setTotal(fresh.data.currentStock)
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(sendAdjustment)

  function chooseLot(value: string) {
    setValue('choice', value)
    setValue('expiresOn', lots?.find((lot) => keyOf(lot) === value)?.expiresOn ?? '')
  }
  /** The lot of the line, with its date only if it changes. */
  function lotOf({ lot, expiresOn }: FormValues) {
    if (!byLot) return {}
    const name = chosenLot ? chosenLot.lot : lot.trim()
    return { ...(name && { lot: name }), ...(name && expiresOn && expiresOn !== chosenLot?.expiresOn && { expiresOn }) }
  }

  return (
    <form noValidate className={styles.form} onSubmit={(event) => void handleSubmit((values) => submit({
      reason: values.reason as AdjustmentReason, notes: values.notes.trim() || null,
      ...(warehouseId && { warehouseId }),
      lines: [{ productId: id, ...lotOf(values), expectedStock: expected as string, countedStock: normalizeQuantity(values.counted) as string }],
    }))(event)}>
      <WarehouseField companyId={companyId} value={warehouseId} disabled={saving}
        onChange={(warehouse) => { setChosen(warehouse); chooseLot('') }} />
      {(byLot ? lots === undefined : expected === undefined) && (query.error && !query.isFetching
        ? <Alert variant="error"><p>{getErrorMessage(query.error)}</p><Button variant="link" onClick={() => void query.refetch()}>{common('retry')}</Button></Alert>
        : <p role="status">{inventory('loadingStock')}</p>)}
      {byLot && lots && (
        <SelectField label={doc('lot')} required disabled={saving} error={errors.choice?.message}
          options={[{ value: '', label: t('chooseLot') }, ...lots.map((lot) => ({ value: keyOf(lot), label: lotWithDate(lot) })), { value: OTHER_LOT, label: t('otherLot') }]}
          {...register('choice', { validate: (value) => value === OTHER_LOT || lots.some((lot) => keyOf(lot) === value) || t('chooseLot'), onChange: (event: { target: { value: string } }) => chooseLot(event.target.value) })} />
      )}
      {byLot && choice === OTHER_LOT && (
        <TextField label={t('newLot')} required maxLength={LOT_MAX} autoComplete="off" placeholder={inventory('lotExample')} error={errors.lot?.message}
          {...register('lot', {
            shouldUnregister: true,
            validate: (text) => (text.trim() === '' ? t('lotRequired') : lots?.some((lot) => lot.lot === text.trim()) ? t('lotRepeated') : true),
          })} />
      )}
      {byLot && (choice === OTHER_LOT || chosenLot?.lot) && (
        <TextField label={inventory('expiryDate')} type="date" required={Boolean(chosenLot?.expiresOn)} hint={chosenLot ? t('lotDateHint') : inventory('expiryHint')}
          {...register('expiresOn', { required: chosenLot?.expiresOn ? common('required') : false })} error={errors.expiresOn?.message} />
      )}
      {expected !== undefined && (
        <p><StrongText>{t(byLot ? 'stockNowLot' : 'stockNow', { quantity: formatQuantity(expected), name: product.name })}</StrongText></p>
      )}
      {notice && <Alert variant="error">{notice}</Alert>}
      <SelectField label={doc('reason')} required options={REASON_OPTIONS} {...register('reason', { required: t('selectReason') })}
        error={errors.reason?.message} />
      <TextField label={t('realStock')} required inputMode="decimal" autoComplete="off"
        {...register('counted', {
          validate: (text, values) => countedProblem(text, expected ?? '0', values.reason || 'COUNT', decimals) ?? true,
        })} error={errors.counted?.message} />
      <TextAreaField label={t('explanation')} rows={3} maxLength={ADJUSTMENT_NOTES_MAX} required={reason !== '' && needsDifference(reason)}
        placeholder={t('explanationExample')}
        {...register('notes', {
          validate: (text, values) => values.reason === '' || !needsDifference(values.reason) || text.trim() !== '' || NOTES_REQUIRED,
        })} error={errors.notes?.message} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" disabled={byLot ? lots === undefined : expected === undefined} loading={saving} loadingText={common('saving')}>{t('saveAdjustment')}</Button>
      </Actions>
    </form>
  )
}
