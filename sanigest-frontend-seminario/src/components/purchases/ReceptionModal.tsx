import { zodResolver } from '@hookform/resolvers/zod'
import { Fragment, useCallback, useEffect, useState } from 'react'
import { useFieldArray, useForm, useWatch } from 'react-hook-form'
import { LOT_MAX } from '@/services/inventory/lots'
import { SerialsField } from '@/components/inventory/SerialsField'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { useGetProductQuery } from '@/apis/products/productsApi'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, TextAreaField, TextField } from '@/components/ui'
import { useCreateReceptionMutation } from '@/apis/purchases/purchasesApi'
import {
  arrivedLines, pendingProducts, receivedLine, RECEPTION_NOTES_MAX, receptionDefaults, receptionSchema, toReceptionRequest,
  NOT_CONTROLLED, type ControlledProducts, type ReceptionFormValues,
} from '@/schemas/receptions'
import type { CreateReceptionRequest, PurchaseReceptions } from '@/types/purchases'
import styles from './PurchaseReceptions.module.css'
import { RECEPTION_TITLE, RECEPTION_CHANGED, RECEPTION_UNCERTAIN } from '@/constants/purchases'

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
  const [controlled, setControlled] = useState(NOT_CONTROLLED)
  const { byLot, bySerial } = controlled
  const onControlled = useCallback((by: keyof ControlledProducts, productId: string) =>
    setControlled((all) => (all[by].has(productId) ? all : { ...all, [by]: new Set([...all[by], productId]) })), [])
  const { control, register, handleSubmit, setError, getValues, setValue, clearErrors, formState: { errors } } = useForm<ReceptionFormValues>({
    resolver: zodResolver(receptionSchema(pending, decimals, today, controlled)), defaultValues: receptionDefaults(pending, today),
  })
  const { fields, insert, remove } = useFieldArray({ control, name: 'lines' })
  const lines = useWatch({ control, name: 'lines' })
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

  /** `lines.N` only counts the lines sent: the form also has those that did not arrive. `false` if something is left without a field. */
  function showServerErrors(failure: unknown, body: CreateReceptionRequest): boolean {
    const messages = Object.entries(isApiError(failure) ? failure.fieldErrors : {})
    const sent = arrivedLines(getValues('lines'), controlled)
    return messages.length > 0 && messages.map(([field, message]) => {
      const [, position, name] = /^lines\.(\d+)\.(\w+)$/.exec(field) ?? []
      const index = sent[Number(position)]?.index
      if (index !== undefined) {
        const lotField = name === 'lot' || name === 'expiresOn'
        const { productId } = body.lines[Number(position)]
        // If the product could not be read, this is how it is known that the product is controlled by lot or serial number.
        if (lotField) onControlled('byLot', productId)
        if (name === 'serials') onControlled('bySerial', productId)
        setError(`lines.${index}.${lotField || name === 'serials' ? name : 'quantity'}`, { message })
      }
      else if (field === 'receptionDate' || field === 'notes') setError(field, { message })
      else return false
      return true
    }).every(Boolean)
  }

  return (
    <form noValidate className={styles.form}
      onSubmit={(event) => void handleSubmit((values) => submit({
        ...toReceptionRequest(values, data.purchaseVersion, controlled), ...(warehouse && { warehouseId: warehouse }),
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
      {pending.map(({ productId, productName, ...product }) => {
        const amounts = { pending: formatQuantity(product.pending), ordered: formatQuantity(product.ordered) }
        const own = fields.flatMap((field, index) => (lines[index]?.productId === productId ? [{ id: field.id, index }] : []))
        if (bySerial.has(productId)) {
          const { id, index } = own[0]
          const problems = errors.lines?.[index]
          return (
            <SerialsField key={id} label={t('serialsOf', { product: productName })} hint={t('pendingSerials', amounts)} disabled={saving}
              value={lines[index]?.serials ?? []} error={problems?.serials?.message ?? problems?.quantity?.message}
              onChange={(serials) => { clearErrors('lines'); setValue(`lines.${index}.serials`, serials, { shouldDirty: true }) }} />
          )
        }
        if (!byLot.has(productId)) {
          const { id, index } = own[0]
          return (
            <Fragment key={productId}>
              <TrackingReader companyId={companyId} productId={productId} onControlled={onControlled} />
              <TextField key={id} label={t('quantityReceivedOf', { product: productName })} inputMode="decimal" autoComplete="off" placeholder="0"
                hint={t('pendingOf', amounts)} {...register(`lines.${index}.quantity`)} error={errors.lines?.[index]?.quantity?.message} />
            </Fragment>
          )
        }
        return (
          <fieldset key={productId} className={styles.lots}>
            <legend>{t('lotsOf', { product: productName })}</legend>
            <p>{t('pendingLots', amounts)}</p>
            {own.map(({ id, index }, position) => {
              const problems = errors.lines?.[index]
              const number = position + 1
              return (
                <div key={id} className={styles.lot}>
                  <TextField label={t('lotOfNumber', { number })} required maxLength={LOT_MAX} autoComplete="off" placeholder={inventory('lotExample')}
                    {...register(`lines.${index}.lot`)} error={problems?.lot?.message} />
                  <TextField label={t('expiryOfLot', { number })} type="date" {...register(`lines.${index}.expiresOn`)} error={problems?.expiresOn?.message} />
                  <TextField label={t('quantityOfLot', { number })} inputMode="decimal" autoComplete="off" placeholder="0"
                    {...register(`lines.${index}.quantity`)} error={problems?.quantity?.message} />
                  {own.length > 1 && (
                    <Button variant="link" disabled={saving} onClick={() => remove(index)} aria-label={t('removeLot', { number })}>{common('delete')}</Button>
                  )}
                </div>
              )
            })}
            <div>
              <Button variant="link" disabled={saving} aria-label={`${t('anotherLot')} (${productName})`}
                onClick={() => insert((own.at(-1)?.index ?? -1) + 1, receivedLine(productId), { shouldFocus: false })}>{t('anotherLot')}</Button>
            </div>
          </fieldset>
        )
      })}
      <TextAreaField label={doc('remarks')} rows={3} maxLength={RECEPTION_NOTES_MAX} placeholder={t('receptionPlaceholder')}
        {...register('notes')} error={errors.notes?.message} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={common('recording')}>{RECEPTION_TITLE}</Button>
      </Actions>
    </form>
  )
}

/**
 * Finds out if a product is controlled by lot or by serial number; whoever receives can read it. Until it is known it is received
 * without them, and the server says so if they are missing.
 */
function TrackingReader({ companyId, productId, onControlled }: {
  companyId: number; productId: string; onControlled: (by: keyof ControlledProducts, productId: string) => void
}) {
  const { data } = useGetProductQuery({ companyId, id: productId })
  const tracking = data?.tracking
  useEffect(() => {
    if (tracking === 'LOT') onControlled('byLot', productId)
    if (tracking === 'SERIAL') onControlled('bySerial', productId)
  }, [tracking, productId, onControlled])
  return null
}
