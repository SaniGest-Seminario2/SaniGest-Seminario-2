import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { METHODS_WITH_REFERENCE, takesReference } from '@/types/sharedLedger'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { FormNotice } from '@/components/common/FormNotice'
import { UnsavedChangesDialog } from '@/components/common/UnsavedChangesDialog'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { runAfterUnsavedCheck } from '@/shared/lib/unsavedChanges'
import { Actions, Alert, Button, Modal, MoneyInput, SelectField, TextAreaField, TextField } from '@/components/ui'
import { useCreateMovementMutation } from '@/apis/movements/movementsApi'
import { useGetMoneyAccountsQuery } from '@/apis/money-accounts/moneyAccountsApi'
import { accountLabel } from '@/services/shared-ledger/accountLabel'
import { categoryLabel, taxTypeLabel } from '@/services/movements/labels'
import {
  CONCEPT_MAX, movementFormDefaults, movementSchema, NOTES_MAX, PARTY_MAX, REFERENCE_MAX, toMovementRequest, visibleFields,
  type MovementFormOutput, type MovementFormValues,
} from '@/schemas/movements'
import {
  MANUAL_CATEGORIES, METHOD_LABELS, MOVEMENT_TAX_TYPES, MOVEMENT_TYPES, PAYMENT_METHODS, TYPE_LABELS,
  type CreateMovementRequest, type MovementType,
} from '@/types/movements'
import styles from './Movements.module.css'
import { NEW_TITLE, NEW_NOTE, SUBMIT_LABEL, UNCERTAIN } from '@/constants/movements'

const t = translator('movements')
const common = translator('common')
const doc = translator('documents')

const TYPE_OPTIONS = MOVEMENT_TYPES.map((value) => ({ value, label: TYPE_LABELS[value] }))
const TAX_TYPE_OPTIONS = [{ value: '', label: t('selectTaxType') }, ...MOVEMENT_TAX_TYPES.map((value) => ({ value, label: taxTypeLabel(value) }))]
const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: METHOD_LABELS[value] }))

type Props = {
  open: boolean
  onClose: () => void
  /** Values it opens with, if they are already known. */
  initial?: Partial<MovementFormValues>
  /** After recording, with the number (`MOV-…`) and the id. */
  onRegistered: (number: string, id: string) => void
}

/**
 * `#modal-movimiento` of the mockup. The form is mounted on each opening: one `Idempotency-Key` per opening. The unsaved
 * changes notice covers closing the modal, leaving the route and changing company; it goes outside the modal so that its
 * Escape does not reach it too.
 */
export function NewMovementModal({ open, onClose, initial, onRegistered }: Props) {
  const [busy, setBusy] = useState(false)
  const [dirty, setDirty] = useState(false)
  const requestClose = () => runAfterUnsavedCheck(onClose)
  return (
    <>
      <Modal open={open} title={NEW_TITLE} onClose={requestClose} busy={busy} className={styles.formModal}>
        {open && <MovementForm initial={initial} onCancel={requestClose} onSaved={(number, id) => { onClose(); onRegistered(number, id) }}
          onBusy={setBusy} onDirty={setDirty} />}
      </Modal>
      <UnsavedChangesDialog when={open && dirty} />
    </>
  )
}

type FormProps = Pick<Props, 'initial'> & {
  onCancel: () => void
  onSaved: (number: string, id: string) => void
  onBusy: (busy: boolean) => void
  onDirty: (dirty: boolean) => void
}

function MovementForm({ initial, onCancel, onSaved, onBusy, onDirty }: FormProps) {
  const companyId = useActiveCompanyId() as number
  const [today] = useState(() => todayIso())
  const { control, register, handleSubmit, setError, setValue, clearErrors, formState: { errors, isDirty } } =
    useForm<MovementFormValues, unknown, MovementFormOutput>({
      resolver: zodResolver(movementSchema({ today })), defaultValues: { ...movementFormDefaults(today), ...initial },
    })
  const [type, category, method, amount] = useWatch({ control, name: ['type', 'category', 'method', 'amount'] })
  const transfer = type === 'INTERNAL_TRANSFER'
  const needsReference = !transfer && METHODS_WITH_REFERENCE.includes(method)
  const idempotency = useIdempotencyKey()
  const [create] = useCreateMovementMutation()
  const accounts = useGetMoneyAccountsQuery({ companyId })
  const accountOptions = [
    { value: '', label: accounts.isLoading ? common('loadingAccounts') : common('selectAccount') },
    ...(accounts.data ?? []).filter((account) => account.active).map((account) => ({ value: account.id, label: accountLabel(account) })),
  ]
  /** With `retry` it is not known whether it was recorded: only that same body can be repeated. */
  const [notice, setNotice] = useState<{ text: string; retry?: CreateMovementRequest } | null>(null)
  const uncertain = notice?.retry !== undefined

  useEffect(() => {
    onDirty(isDirty)
    return () => onDirty(false)
  }, [isDirty, onDirty])

  function changeType(next: MovementType) {
    setValue('type', next, { shouldDirty: true })
    setValue('category', MANUAL_CATEGORIES[next][0] ?? '', { shouldDirty: true })
    // The rules change with the type: the previous one's notices are no longer valid.
    clearErrors()
  }

  async function send(body: CreateMovementRequest) {
    onBusy(true)
    try {
      const { data, error } = await create({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
      if (data) {
        onSaved(data.number, data.id)
        return
      }
      const rejected = isApiError(error) && (error.status === 400 || error.status === 403)
      // After a 504, another failure of the retry (503, network) does not clarify either whether the first one was recorded.
      if (isUncertainWrite(error) || (uncertain && !rejected)) {
        setNotice({ text: UNCERTAIN, retry: body })
        return
      }
      if (isApiError(error) && error.status === 400) idempotency.rejected()
      const other = applyServerErrors(error, setError, visibleFields(body))
      setNotice(other ? { text: other } : null)
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => submit(toMovementRequest(values)))

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate>
      <p className={styles.note}>{NEW_NOTE}</p>
      <FormNotice>
        {notice && (
          <Alert variant="error">
            <p>{notice.text}</p>
            {notice.retry && (
              <Button variant="link" onClick={() => void submit(notice.retry as CreateMovementRequest)} disabled={saving}>{common('retry')}</Button>
            )}
          </Alert>
        )}
        {accounts.error && !accounts.data && (
          <Alert variant="error">
            <p>{common('accountsFailed', { reason: getErrorMessage(accounts.error) })}</p>
            <Button variant="link" onClick={() => void accounts.refetch()} disabled={accounts.isFetching}>{common('retry')}</Button>
          </Alert>
        )}
      </FormNotice>
      <fieldset className={styles.grid} disabled={uncertain} aria-label={NEW_TITLE}>
        <Controller control={control} name="type" render={({ field }) => (
          <SelectField label={common('type')} options={TYPE_OPTIONS} name={field.name} ref={field.ref} value={field.value} onBlur={field.onBlur}
            error={errors.type?.message} onChange={(event) => changeType(event.target.value as MovementType)} />
        )} />
        <TextField label={doc('date')} type="date" required max={today} error={errors.date?.message} {...register('date')} />
        {!transfer && (
          <SelectField label={t('category')} required options={MANUAL_CATEGORIES[type].map((value) => ({ value, label: categoryLabel(value) }))}
            error={errors.category?.message} {...register('category')} />
        )}
        {!transfer && category === 'TAX_PAYMENT' && (
          <SelectField label={t('taxType')} required options={TAX_TYPE_OPTIONS} error={errors.taxType?.message} {...register('taxType')} />
        )}
        <TextField label={doc('concept')} required maxLength={CONCEPT_MAX} autoComplete="off" error={errors.concept?.message} {...register('concept')} />
        {!transfer && (
          <SelectField label={t('paymentMethod')} options={METHOD_OPTIONS} error={errors.method?.message}
            {...register('method', { onChange: () => clearErrors('reference') })} />
        )}
        <SelectField label={type === 'INCOME' ? t('targetAccount') : t('sourceAccount')} required options={accountOptions}
          error={errors.account?.message}
          // Changing the source may resolve the destination's "Selecciona una cuenta diferente."
          {...register('account', { onChange: () => clearErrors('destinationAccount') })} />
        {transfer && (
          <SelectField label={t('targetAccount')} required options={accountOptions} error={errors.destinationAccount?.message}
            {...register('destinationAccount')} />
        )}
        {!transfer && (
          <TextField label={t('party')} maxLength={PARTY_MAX} autoComplete="off" error={errors.party?.message} {...register('party')} />
        )}
        {(transfer || takesReference(method)) && (
          <TextField label={t('bankReference')} required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
            hint={needsReference ? doc('referenceHint') : undefined} error={errors.reference?.message} {...register('reference')} />
        )}
        <Controller control={control} name="amount" render={({ field, fieldState }) => (
          <MoneyInput label={t('amountField')} showPrefix={false} required allowEmpty value={field.value} onChange={field.onChange}
            onBlur={field.onBlur} name={field.name} ref={field.ref} error={fieldState.error?.message} />
        )} />
        <TextAreaField label={doc('remarks')} rows={3} maxLength={NOTES_MAX} error={errors.notes?.message} {...register('notes')} />
      </fieldset>
      <p className={styles.summary} aria-live="polite">
        {t(transfer ? 'transferPreview' : 'amountPreview', { amount: formatMoney(amount || '0.00') })}
      </p>
      <Actions>
        <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={common('recording')} disabled={uncertain}>{SUBMIT_LABEL}</Button>
      </Actions>
    </form>
  )
}
