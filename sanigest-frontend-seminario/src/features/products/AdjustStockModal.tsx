import { useState } from 'react'
import { useForm, useWatch } from 'react-hook-form'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { useAdjustStockMutation, useLazyGetProductQuery } from './api/productsApi'
import {
  ADJUSTMENT_NOTES_MAX, ADJUSTMENT_REASON_LABELS, ADJUSTMENT_REASONS, countedProblem, needsDifference, NOTES_REQUIRED,
  type AdjustmentReason, type AdjustStockRequest,
} from './model/adjustments'
import type { ProductDetail } from './model/types'
import { useQuantityDecimals } from './model/useQuantityDecimals'
import styles from './StockAdjustments.module.css'

const TITLE = 'Ajustar existencias'
const UNCERTAIN = 'No sabemos si el ajuste se registró: la conexión tardó demasiado. Vuelve a intentarlo: no se registrará dos veces.'
const REASON_OPTIONS = [
  { value: '', label: 'Selecciona un motivo' }, ...ADJUSTMENT_REASONS.map((value) => ({ value, label: ADJUSTMENT_REASON_LABELS[value] })),
]

type Props = {
  open: boolean
  product: ProductDetail
  onClose: () => void
  /** Tras el registro, con el número (`AJU-…`). */
  onAdjusted: (number: string) => void
}

/** Corrige las existencias de un producto con lo que hay de verdad. */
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
  // Las que ve quien cuenta: no cambian solas mientras escribe; el servidor avisa si ya son otras.
  const [expected, setExpected] = useState(product.currentStock ?? '0')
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
      if (fresh.data?.currentStock) setExpected(fresh.data.currentStock)
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)

  return (
    <form noValidate className={styles.form} onSubmit={(event) => void handleSubmit((values) => submit({
      reason: values.reason as AdjustmentReason, notes: values.notes.trim() || null,
      lines: [{ productId: id, expectedStock: expected, countedStock: normalizeQuantity(values.counted) as string }],
    }))(event)}>
      <p>Según SaniGest hay <strong>{formatQuantity(expected)}</strong> de {product.name}. Escribe cuánto hay de verdad.</p>
      {notice && <Alert variant="error">{notice}</Alert>}
      <SelectField label="Motivo" required options={REASON_OPTIONS} {...register('reason', { required: 'Selecciona un motivo' })}
        error={errors.reason?.message} />
      <TextField label="Existencias reales" required inputMode="decimal" autoComplete="off"
        {...register('counted', {
          validate: (text, values) => countedProblem(text, expected, values.reason || 'COUNT', decimals) ?? true,
        })} error={errors.counted?.message} />
      <TextAreaField label="Explicación" rows={3} maxLength={ADJUSTMENT_NOTES_MAX} required={reason !== '' && needsDifference(reason)}
        placeholder="Ej.: Dos cajas se mojaron en el almacén"
        {...register('notes', {
          validate: (text, values) => values.reason === '' || !needsDifference(values.reason) || text.trim() !== '' || NOTES_REQUIRED,
        })} error={errors.notes?.message} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Guardando…">Guardar ajuste</Button>
      </Actions>
    </form>
  )
}
