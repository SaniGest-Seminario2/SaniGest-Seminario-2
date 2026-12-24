import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { useQuantityDecimals } from '@/features/products/model/useQuantityDecimals'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { todayIso } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, TextAreaField, TextField } from '@/shared/ui'
import { useCreateReceptionMutation } from './api/purchasesApi'
import {
  pendingProducts, RECEPTION_NOTES_MAX, receptionDefaults, receptionSchema, toReceptionRequest, type ReceptionFormValues,
} from './model/receptionSchema'
import type { CreateReceptionRequest, PurchaseReceptions } from './model/types'
import styles from './PurchaseReceptions.module.css'

export const RECEPTION_TITLE = 'Registrar recepción'
export const RECEPTION_CHANGED = 'La compra cambió mientras la registrabas. Revisa lo pendiente y vuelve a intentarlo.'
export const RECEPTION_UNCERTAIN = 'No sabemos si la recepción se registró: el servidor tardó demasiado en responder. Reintenta: con la misma clave no se duplica.'

type Props = {
  open: boolean
  companyId: number
  data: PurchaseReceptions
  /** Relee lo pendiente tras un 409. */
  refetch: () => PromiseLike<{ data?: PurchaseReceptions }>
  onClose: () => void
  /** Tras el registro, con el número (`RCP-…`). */
  onRegistered: (number: string) => void
}

/** "Registrar recepción": cuánto llegó de cada producto pendiente. */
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
      {/* Con otra versión el formulario se rehace: lo pendiente ya es distinto, y la clave también debe serlo. */}
      <ReceptionForm key={data.purchaseVersion} data={data} onClose={close} onBusy={setBusy} onChanged={() => setChanged(true)} {...rest} />
    </Modal>
  )
}

type FormProps = Omit<Props, 'open'> & { onBusy: (busy: boolean) => void; onChanged: () => void }

function ReceptionForm({ companyId, data, refetch, onClose, onRegistered, onBusy, onChanged }: FormProps) {
  const [today] = useState(() => todayIso())
  const decimals = useQuantityDecimals(companyId)
  const pending = pendingProducts(data)
  const { register, handleSubmit, setError, formState: { errors } } = useForm<ReceptionFormValues>({
    resolver: zodResolver(receptionSchema(pending, decimals, today)), defaultValues: receptionDefaults(pending, today),
  })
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

  /** `lines.N` cuenta solo los productos enviados: se busca su campo por el producto. `false` si algo queda sin campo. */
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
      onSubmit={(event) => void handleSubmit((values) => submit(toReceptionRequest(values, pending, data.purchaseVersion)))(event)}>
      <p>Indica cuánto llegó de cada producto. Esas cantidades se suman a las existencias; lo demás queda pendiente.</p>
      {notice && (
        <Alert variant="error">
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateReceptionRequest)}>Reintentar</Button>}
        </Alert>
      )}
      <TextField label="Fecha de recepción" type="date" required max={today} {...register('receptionDate')} error={errors.receptionDate?.message} />
      {pending.map((product, i) => (
        <TextField key={product.productId} label={`Cantidad recibida de ${product.productName}`} inputMode="decimal" autoComplete="off" placeholder="0"
          hint={`Pendiente: ${formatQuantity(product.pending)} de ${formatQuantity(product.ordered)}. Deja 0 si no llegó.`}
          {...register(`quantities.${i}.value`)} error={errors.quantities?.[i]?.value?.message} />
      ))}
      <TextAreaField label="Observaciones" rows={3} maxLength={RECEPTION_NOTES_MAX} placeholder="Ej.: Una caja llegó golpeada"
        {...register('notes')} error={errors.notes?.message} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Registrando…">{RECEPTION_TITLE}</Button>
      </Actions>
    </form>
  )
}
