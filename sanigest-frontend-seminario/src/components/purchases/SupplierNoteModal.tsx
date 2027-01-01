import { zodResolver } from '@hookform/resolvers/zod'
import { useState } from 'react'
import { Controller, useForm, useWatch, type Control } from 'react-hook-form'
import { SerialsField } from '@/components/inventory/SerialsField'
import { WarehouseField } from '@/components/warehouses/WarehouseField'
import { useQuantityDecimals } from '@/hooks/company-settings/useQuantityDecimals'
import { AccountField } from '@/components/shared-ledger/AccountField'
import { AddedTaxesFields } from '@/components/shared-ledger/AddedTaxesFields'
import { addedTaxesFormValues, addedTaxesOf, type AddedTaxesFormValues } from '@/services/shared-ledger/addedTaxes'
import { REFERENCE_MAX } from '@/schemas/sharedLedger'
import { METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, takesReference } from '@/types/sharedLedger'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { addMoney, toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, Modal, MoneyInput, SelectField, TextAreaField, TextField } from '@/components/ui'
import { useCreateSupplierNoteMutation, useGetPurchaseQuery, useGetSupplierNotesQuery } from '@/apis/purchases/purchasesApi'
import {
  itbisRateOf, NOTE_ITBIS_LABELS, NOTE_ITBIS_RATES, NOTE_KIND_LABELS, NOTE_KINDS, noteItbis, notePreview, REASON_MAX,
  supplierNoteSchema, toSupplierNoteRequest,
  type CreateSupplierNoteRequest, type NoteItbisRate, type SupplierNoteFormValues, type SupplierNotes,
} from '@/services/purchases/supplierNotes'
import type { PurchaseDetail } from '@/types/purchases'
import styles from './SupplierNotes.module.css'
import { NOTE_TITLE, NOTE_TAXES_LABEL, NOTE_CHANGED, NOTE_UNCERTAIN } from '@/constants/purchases'

const t = translator('purchases')
const common = translator('common')
const doc = translator('documents')
const inventory = translator('inventory')

const KIND_OPTIONS = NOTE_KINDS.map((value) => ({ value, label: NOTE_KIND_LABELS[value] }))
const RATE_OPTIONS = NOTE_ITBIS_RATES.map((value) => ({ value, label: NOTE_ITBIS_LABELS[value] }))
const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))
const FIELDS = ['kind', 'ncf', 'noteDate', 'reason', 'goodsAmount', 'servicesAmount', 'itbis',
  'taxes.selectiveTax', 'taxes.otherTaxes', 'taxes.legalTip', 'paymentMethod', 'paymentAccount', 'paymentReference'] as const
const AMOUNTS = [
  { name: 'goodsAmount', label: t('goodsField') }, { name: 'servicesAmount', label: t('servicesField') },
] as const

type Props = { purchase: PurchaseDetail; data: SupplierNotes; onClose: () => void; onRegistered: (number: string) => void }

/** Records the credit or debit note the supplier sent, with its amounts exactly as they come in the document. */
export function SupplierNoteModal({ open, ...props }: Props & { open: boolean }) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={NOTE_TITLE} onClose={props.onClose} busy={busy} wide>
      {open && <SupplierNoteForm {...props} onBusy={setBusy} />}
    </Modal>
  )
}

function SupplierNoteForm({ purchase: currentPurchase, data, onClose, onRegistered, onBusy }: Props & { onBusy: (busy: boolean) => void }) {
  const [today] = useState(() => todayIso())
  const quantityDecimals = useQuantityDecimals(currentPurchase.companyId)
  const { refetch: refetchPurchase } = useGetPurchaseQuery({ companyId: currentPurchase.companyId, id: currentPurchase.id })
  const { refetch: refetchNotes } = useGetSupplierNotesQuery({ companyId: currentPurchase.companyId, purchaseId: currentPurchase.id })
  const [warehouse, setWarehouse] = useState(currentPurchase.warehouseId ?? '')
  const [create] = useCreateSupplierNoteMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<{ text: string; retry?: CreateSupplierNoteRequest; version?: number } | null>(null)
  const { control, register, handleSubmit, setError, setValue, clearErrors, formState: { errors } } = useForm<SupplierNoteFormValues>({
    resolver: zodResolver(supplierNoteSchema({ purchase: currentPurchase, data, quantityDecimals, today })),
    defaultValues: {
      kind: 'CREDIT', ncf: '', noteDate: today, reason: '', goodsAmount: '0.00', servicesAmount: '0.00', itbis: '0.00',
      taxes: addedTaxesFormValues(), returned: {}, returnedSerials: {},
      paymentMethod: 'CASH', paymentAccount: '', paymentReference: '',
    },
    mode: 'onTouched',
  })
  const [kind, goodsAmount, servicesAmount, itbis, taxes, method] = useWatch({
    control, name: ['kind', 'goodsAmount', 'servicesAmount', 'itbis', 'taxes', 'paymentMethod'],
  })
  const returnedSerials = useWatch({ control, name: 'returnedSerials' })
  const [rate, setRate] = useState<NoteItbisRate>(() => itbisRateOf(currentPurchase))
  /** With «Otro monto» what was typed is kept. */
  const updateItbis = (goods: string, services: string, next: NoteItbisRate) => {
    if (next !== 'OTHER') setValue('itbis', noteItbis(goods, services, next), { shouldDirty: true, shouldValidate: errors.itbis !== undefined })
  }
  const credit = kind === 'CREDIT'
  const { total, balance, settled } = notePreview(currentPurchase, { kind, goodsAmount, servicesAmount, itbis, taxes: addedTaxesOf(taxes) })
  const needsReference = METHODS_WITH_REFERENCE.includes(method)

  async function send(body: CreateSupplierNoteRequest) {
    onBusy(true)
    try {
      const result = await create({ companyId: currentPurchase.companyId, purchaseId: currentPurchase.id, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onRegistered(result.data.number)
        onClose()
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) setNotice({ text: NOTE_UNCERTAIN, retry: body })
      else if (isApiError(failure) && failure.status === 409) {
        idempotency.renew()
        // What was typed is kept: it is the supplier's document. The balance and what is left to credit change.
        const [purchase, notes] = await Promise.all([refetchPurchase(), refetchNotes()])
        const reread = purchase.data && notes.data && Math.min(purchase.data.version, notes.data.purchaseVersion)
        setNotice({ text: NOTE_CHANGED, version: reread })
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        // The server numbers the products sent; the form stores them by id.
        const mapped = isApiError(failure) ? {
          ...failure,
          fieldErrors: Object.fromEntries(Object.entries(failure.fieldErrors).map(([field, message]) => [
            field.replace(/^returned\.(\d+)\.\w+$/, (all, count: string) => (body.returned?.[Number(count)] ? `returned.${body.returned[Number(count)].productId}` : all)), message])),
        } : failure
        const other = applyServerErrors(mapped, setError, [...FIELDS, ...data.returnable.map((line) => `returned.${line.productId}` as const)])
        setNotice(other ? { text: other } : null)
      }
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)
  // The older of the two reads: if one fell behind, the server answers 409 instead of accepting old data.
  const version = Math.min(currentPurchase.version, data.purchaseVersion)
  // What was read again reaches the screen an instant after the response: until then it cannot be retried.
  const updating = notice?.version !== undefined && version < notice.version
  const onSubmit = handleSubmit((values) => {
    setNotice(null)
    const body = toSupplierNoteRequest(values, currentPurchase, data.returnable, version)
    return submit(body.returned && warehouse ? { ...body, warehouseId: warehouse } : body)
  })

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate className={styles.form}>
      {notice && !updating && (
        <Alert variant={notice.text === NOTE_CHANGED ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateSupplierNoteRequest)}>{common('retry')}</Button>}
        </Alert>
      )}
      <p>{t('noteIntro')}</p>
      <div className={styles.grid}>
        <SelectField label={t('noteKind')} required options={KIND_OPTIONS} error={errors.kind?.message} {...register('kind')} />
        <TextField label={t('noteNcf')} required autoComplete="off" placeholder={t('noteNcfPlaceholder', { ncf: credit ? 'B0400000001' : 'B0300000001' })}
          error={errors.ncf?.message} {...register('ncf')} />
        <TextField label={t('noteDate')} type="date" required min={currentPurchase.documentDate} max={today} error={errors.noteDate?.message} {...register('noteDate')} />
        {AMOUNTS.map(({ name, label }) => (
          <Controller key={name} control={control} name={name} render={({ field }) => (
            <MoneyInput label={label} showPrefix={false} {...field} error={errors[name]?.message}
              onChange={(value) => {
                field.onChange(value)
                updateItbis(name === 'goodsAmount' ? value : goodsAmount, name === 'servicesAmount' ? value : servicesAmount, rate)
              }} />
          )} />
        ))}
        <SelectField label={t('itbisRate')} options={RATE_OPTIONS} value={rate}
          onChange={(event) => {
            const next = event.target.value as NoteItbisRate
            setRate(next)
            updateItbis(goodsAmount, servicesAmount, next)
          }} />
        <Controller control={control} name="itbis" render={({ field }) => (
          <MoneyInput label={doc('taxField', { tax: 'ITBIS' })} showPrefix={false} {...field} disabled={rate !== 'OTHER'} error={errors.itbis?.message}
            hint={rate === 'OTHER' ? t('itbisAsWritten') : t('itbisAutomatic')} />
        )} />
      </div>
      <AddedTaxesFields control={control as unknown as Control<{ taxes: AddedTaxesFormValues }>} label={NOTE_TAXES_LABEL}
        net={addMoney(goodsAmount, servicesAmount)} className={styles.grid} />
      <TextAreaField label={doc('reason')} required maxLength={REASON_MAX} rows={2} placeholder={credit ? t('damagedPlaceholder') : t('priceGapPlaceholder')}
        error={errors.reason?.message} {...register('reason')} />
      {credit && data.returnable.length > 0 && (
        <fieldset className={styles.group}>
          <legend>{t('returnedGoods')}</legend>
          <p>{t('returnedHint')}</p>
          <WarehouseField companyId={currentPurchase.companyId} label={inventory('goodsFrom')} value={warehouse} onChange={setWarehouse} disabled={saving} />
          <div className={styles.grid}>
            {data.returnable.map((line) => (line.serials.length > 0 ? (
              <SerialsField key={line.productId} label={t('serialsOf', { product: line.productName })} hint={t('returnedSerialsHint')} options={line.serials} disabled={saving}
                value={returnedSerials[line.productId] ?? []} error={errors.returned?.[line.productId]?.message}
                onChange={(serials) => {
                  clearErrors(`returned.${line.productId}`)
                  setValue(`returnedSerials.${line.productId}`, serials, { shouldDirty: true })
                  setValue(`returned.${line.productId}`, serials.length === 0 ? '' : String(serials.length), { shouldDirty: true })
                }} />
            ) : (
              <TextField key={line.productId} label={line.productName} inputMode="decimal" autoComplete="off" placeholder="0"
                hint={t('returnableOf', { quantity: formatQuantity(line.quantity) })} error={errors.returned?.[line.productId]?.message}
                {...register(`returned.${line.productId}`)} />
            )))}
          </div>
        </fieldset>
      )}
      <dl className={styles.preview} aria-label={t('noteSummary')} aria-live="polite">
        <div className={styles.total}><dt>{t('noteTotal')}</dt><dd>{formatMoney(total)}</dd></div>
        <div><dt>{t('balanceAfterNote')}</dt><dd>{formatMoney(balance)}</dd></div>
        <div><dt>{credit ? t('supplierRefunds') : t('paidNow')}</dt><dd>{formatMoney(settled)}</dd></div>
      </dl>
      {toCents(settled) > 0n && (
        <fieldset className={styles.group}>
          <legend>{credit ? t('refundMoney') : t('notePayment')}</legend>
          <div className={styles.grid}>
            <SelectField label={doc('methodLabel')} required options={METHOD_OPTIONS} error={errors.paymentMethod?.message} {...register('paymentMethod')} />
            <Controller control={control} name="paymentAccount" render={({ field, fieldState }) => (
              <AccountField method={method} {...field} error={fieldState.error?.message}
                onSuggest={(id) => setValue('paymentAccount', id, { shouldValidate: id !== '' })} />
            )} />
            {takesReference(method) && (
              <TextField label={doc('reference')} required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
                hint={needsReference ? doc('referenceHint') : undefined} error={errors.paymentReference?.message}
                {...register('paymentReference')} />
            )}
          </div>
        </fieldset>
      )}
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving || updating} loadingText={common('recording')}>{t('recordNoteAction')}</Button>
      </Actions>
    </form>
  )
}
