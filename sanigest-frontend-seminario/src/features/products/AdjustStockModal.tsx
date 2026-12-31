import { skipToken } from '@reduxjs/toolkit/query'
import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { useGetStockLevelsQuery } from '@/features/inventory/api/inventoryApi'
import { useWarehouses } from '@/features/inventory/model/useWarehouses'
import { WarehouseField } from '@/features/inventory/WarehouseField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { StrongText } from '@/shared/components/StrongText'
import { translator } from '@/shared/i18n'
import { Actions, Alert, Button, Modal, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { useAdjustStockMutation, useLazyGetProductQuery } from './api/productsApi'
import {
  ADJUSTMENT_NOTES_MAX, ADJUSTMENT_REASON_LABELS, ADJUSTMENT_REASONS, countedProblem, needsDifference, NOTES_REQUIRED,
  type AdjustmentReason, type AdjustStockRequest,
} from './model/adjustments'
import type { ProductDetail } from './model/types'
import { useQuantityDecimals } from './model/useQuantityDecimals'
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
      <AdjustStockForm onClose={onClose} onBusy={setBusy} {...rest} />
    </Modal>
  )
}

type FormValues = { reason: AdjustmentReason | ''; counted: string; notes: string }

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
  const expected = warehouseId ? inWarehouse : total
  const { register, handleSubmit, setError, control, formState: { errors } } = useForm<FormValues>({
    defaultValues: { reason: '', counted: '', notes: '' },
  })
  const reason = useWatch({ control, name: 'reason' })
  const [adjust] = useAdjustStockMutation()
  const [readProduct] = useLazyGetProductQuery()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<string | null>(null)

  async function send(body: AdjustStockRequest) {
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
  const [submit, saving] = useSingleSubmit(send)

  return (
    <form noValidate className={styles.form} onSubmit={(event) => void handleSubmit((values) => submit({
      reason: values.reason as AdjustmentReason, notes: values.notes.trim() || null,
      ...(warehouseId && { warehouseId }),
      lines: [{ productId: id, expectedStock: expected as string, countedStock: normalizeQuantity(values.counted) as string }],
    }))(event)}>
      <WarehouseField companyId={companyId} value={warehouseId} onChange={setChosen} disabled={saving} />
      {expected === undefined
        ? level.error && !level.isFetching
          ? <Alert variant="error"><p>{getErrorMessage(level.error)}</p><Button variant="link" onClick={() => void level.refetch()}>{common('retry')}</Button></Alert>
          : <p role="status">{inventory('loadingStock')}</p>
        : <p><StrongText>{t('stockNow', { quantity: formatQuantity(expected), name: product.name })}</StrongText></p>}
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
        <Button type="submit" disabled={expected === undefined} loading={saving} loadingText={common('saving')}>{t('saveAdjustment')}</Button>
      </Actions>
    </form>
  )
}
