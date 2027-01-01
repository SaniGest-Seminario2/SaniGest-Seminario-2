import { useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { StrongText } from '@/components/common/StrongText'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, MoneyInput, TextAreaField } from '@/components/ui'
import { useRevalueStockMutation } from '@/apis/inventory/stockApi'
import { REVALUATION_REASON_MAX, type RevalueStockRequest } from '@/types/inventory'
import type { ProductDetail } from '@/types/products'
import styles from './StockAdjustments.module.css'

const t = translator('products')
const common = translator('common')
const doc = translator('documents')

type Props = {
  open: boolean
  product: ProductDetail
  onClose: () => void
  /** After recording, with the number (`REV-…`). */
  onRevalued: (number: string) => void
}

/** Corrects what each unit of a product's stock is worth. */
export function RevalueStockModal({ open, onClose, ...rest }: Props) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={t('revalueStock')} onClose={onClose} busy={busy}>
      <RevalueStockForm onClose={onClose} onBusy={setBusy} {...rest} />
    </Modal>
  )
}

function RevalueStockForm({ product, onClose, onRevalued, onBusy }: Omit<Props, 'open'> & { onBusy: (busy: boolean) => void }) {
  const { register, handleSubmit, setError, control, formState: { errors } } = useForm({ defaultValues: { unitCost: '', reason: '' } })
  const [revalue] = useRevalueStockMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<string | null>(null)

  async function sendRevaluation(body: RevalueStockRequest) {
    onBusy(true)
    setNotice(null)
    try {
      const { data, error } = await revalue({ companyId: product.companyId, body, idempotencyKey: idempotency.keyFor(body) })
      if (data) {
        onRevalued(data.number)
        onClose()
        return
      }
      idempotency.rejected()
      if (isUncertainWrite(error)) {
        setNotice(t('revaluationUncertain'))
        return
      }
      const fields = Object.entries(isApiError(error) ? error.fieldErrors : {})
      for (const [field, message] of fields) {
        if (field === 'unitCost' || field === 'reason') setError(field, { message })
        else setNotice(message)
      }
      if (fields.length === 0) setNotice(getErrorMessage(error))
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(sendRevaluation)

  return (
    <form noValidate className={styles.form} onSubmit={(event) => void handleSubmit(({ unitCost, reason }) => submit({
      productId: product.id, unitCost, reason: reason.trim(),
    }))(event)}>
      <p><StrongText>{t('valueNow', {
        quantity: formatQuantity(product.currentStock ?? '0'), name: product.name, value: formatMoney(product.stockValue ?? '0.00'),
      })}</StrongText></p>
      {notice && <Alert variant="error">{notice}</Alert>}
      <Controller control={control} name="unitCost" rules={{ required: t('enterUnitCost') }} render={({ field, fieldState }) => (
        <MoneyInput label={t('newUnitCost')} required allowEmpty hint={t('newUnitCostHint')} error={fieldState.error?.message} {...field} />
      )} />
      <TextAreaField label={doc('reason')} rows={3} required maxLength={REVALUATION_REASON_MAX} placeholder={t('revaluationExample')}
        {...register('reason', { validate: (text) => text.trim() !== '' || t('explainRevaluation') })} error={errors.reason?.message} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={common('saving')}>{t('saveRevaluation')}</Button>
      </Actions>
    </form>
  )
}
