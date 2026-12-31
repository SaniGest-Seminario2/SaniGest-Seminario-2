import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { WarehouseField } from '@/features/inventory/WarehouseField'
import { useQuantityDecimals } from '@/features/products/model/useQuantityDecimals'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, TextAreaField, TextField } from '@/shared/ui'
import { useCreateReceptionMutation } from './api/purchasesApi'
import {
  pendingProducts, RECEPTION_NOTES_MAX, receptionDefaults, receptionSchema, toReceptionRequest, type ReceptionFormValues,
} from './model/receptionSchema'
import type { CreateReceptionRequest, PurchaseReceptions } from './model/types'
import styles from './PurchaseReceptions.module.css'
import { RECEPTION_TITLE, RECEPTION_CHANGED, RECEPTION_UNCERTAIN } from './model/texts'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

type Props = {
  open: boolean
  companyId: number
  /** That of the purchase. */
  warehouseId: string | null
  data: PurchaseReceptions
  /** Reads again what is pending after a 409. */
  refetch: () => PromiseLike<{ data?: PurchaseReceptions }>
  onClose: () => void
  /** After recording, with the number (`RCP-…`). */
  onRegistered: (number: string) => void
}

/** "Registrar recepción": how much arrived of each pending product. */
export function ReceptionModal({ open, data, onClose, ...rest }: Props) {
  const [busy, setBusy] = useState(false)
  const [changed, setChanged] = useState(false)
  function close() {
    setChanged(false)
    onClose()
  }
  return (
    <Modal open={open} title={RECEPTION_TITLE} onClose={close} busy={busy}>
      {changed && <Alert variant="info">{RECEPTION_CHANGED}</Alert>}
      {/* With another version the form is rebuilt: what is pending is already different, and the key must be too. */}
      <ReceptionForm key={data.purchaseVersion} data={data} onClose={close} onBusy={setBusy} onChanged={() => setChanged(true)} {...rest} />
    </Modal>
  )
}

type FormProps = Omit<Props, 'open'> & { onBusy: (busy: boolean) => void; onChanged: () => void }

function ReceptionForm({ companyId, warehouseId, data, refetch, onClose, onRegistered, onBusy, onChanged }: FormProps) {
  const [today] = useState(() => todayIso())
  const decimals = useQuantityDecimals(companyId)
  const pending = pendingProducts(data)
  const { register, handleSubmit, setError, formState: { errors } } = useForm<ReceptionFormValues>({
    resolver: zodResolver(receptionSchema(pending, decimals, today)), defaultValues: receptionDefaults(pending, today),
  })
  const [warehouse, setWarehouse] = useState(warehouseId ?? '')
  const [create] = useCreateReceptionMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<{ text: string; retry?: CreateReceptionRequest } | null>(null)

  async function send(body: CreateReceptionRequest) {
    onBusy(true)
    try {
      const result = await create({ companyId, purchaseId: data.purchaseId, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onRegistered(result.data.reception.number)
        onClose()
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) setNotice({ text: RECEPTION_UNCERTAIN, retry: body })
      else if (isApiError(failure) && failure.status === 409) {
        idempotency.renew()
        setNotice(null)
        onChanged()
        const { data: fresh } = await refetch()
        if (fresh?.receptionStatus === 'COMPLETE') onClose()
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        setNotice(showServerErrors(failure, body) ? null : { text: getErrorMessage(failure) })
      }
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)

  /** `lines.N` only counts the products sent: their field is found by the product. `false` if something is left without a field. */
  function showServerErrors(failure: unknown, body: CreateReceptionRequest): boolean {
    const fields = Object.entries(isApiError(failure) ? failure.fieldErrors : {})
    return fields.length > 0 && fields.map(([field, message]) => {
      const line = /^lines\.(\d+)\./.exec(field)
      const index = line ? pending.findIndex((p) => p.productId === body.lines[Number(line[1])]?.productId) : -1
      if (index >= 0) setError(`quantities.${index}.value`, { message })
      else if (field === 'receptionDate' || field === 'notes') setError(field, { message })
      else return false
      return true
    }).every(Boolean)
  }

  return (
    <form noValidate className={styles.form}
      onSubmit={(event) => void handleSubmit((values) => submit({
        ...toReceptionRequest(values, pending, data.purchaseVersion), ...(warehouse && { warehouseId: warehouse }),
      }))(event)}>
      <p>{t('receptionIntro')}</p>
      {notice && (
        <Alert variant="error">
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateReceptionRequest)}>{common('retry')}</Button>}
        </Alert>
      )}
      <TextField label={t('receptionDate')} type="date" required max={today} {...register('receptionDate')} error={errors.receptionDate?.message} />
      <WarehouseField companyId={companyId} label={inventory('goodsTo')} value={warehouse} onChange={setWarehouse} disabled={saving} />
      {pending.map((product, i) => (
        <TextField key={product.productId} label={t('quantityReceivedOf', { product: product.productName })} inputMode="decimal" autoComplete="off" placeholder="0"
          hint={t('pendingOf', { pending: formatQuantity(product.pending), ordered: formatQuantity(product.ordered) })}
          {...register(`quantities.${i}.value`)} error={errors.quantities?.[i]?.value?.message} />
      ))}
      <TextAreaField label={doc('remarks')} rows={3} maxLength={RECEPTION_NOTES_MAX} placeholder={t('receptionPlaceholder')}
        {...register('notes')} error={errors.notes?.message} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={common('recording')}>{RECEPTION_TITLE}</Button>
      </Actions>
    </form>
  )
}
