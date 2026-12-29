import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { METHODS_WITH_REFERENCE, takesReference } from '@/features/shared-ledger/model/types'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { FormNotice } from '@/shared/components/FormNotice'
import { UnsavedChangesDialog } from '@/shared/components/UnsavedChangesDialog'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { runAfterUnsavedCheck } from '@/shared/lib/unsavedChanges'
import { Actions, Alert, Button, Modal, MoneyInput, SelectField, TextAreaField, TextField } from '@/shared/ui'
import { useCreateMovementMutation, useGetMoneyAccountsQuery } from './api/movementsApi'
import {
  CONCEPT_MAX, movementFormDefaults, movementSchema, NOTES_MAX, PARTY_MAX, REFERENCE_MAX, toMovementRequest, visibleFields,
  type MovementFormOutput, type MovementFormValues,
} from './model/schemas'
import {
  MANUAL_CATEGORIES, METHOD_LABELS, MOVEMENT_TYPES, PAYMENT_METHODS, TYPE_LABELS,
  type CreateMovementRequest, type MovementType,
} from './model/types'
import styles from './Movements.module.css'

export const NEW_TITLE = 'Nuevo movimiento'
export const NEW_NOTE = 'Solo registra operaciones no contabilizadas en otros módulos.'
export const SUBMIT_LABEL = 'Registrar movimiento'
export const UNCERTAIN = 'No sabemos si el movimiento se registró: la conexión tardó demasiado. Vuelve a intentarlo: no se registrará dos veces.'

const TYPE_OPTIONS = MOVEMENT_TYPES.map((value) => ({ value, label: TYPE_LABELS[value] }))
const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: METHOD_LABELS[value] }))

type Props = {
  open: boolean
  onClose: () => void
  /** Valores con los que se abre, si ya se conocen. */
  initial?: Partial<MovementFormValues>
  /** Tras el registro, con el número (`MOV-…`) y el id. */
  onRegistered: (number: string, id: string) => void
}

/**
 * `#modal-movimiento` de la maqueta. El formulario se monta en cada apertura: una `Idempotency-Key` por apertura. El
 * aviso de cambios sin guardar cubre cerrar el modal, salir de la ruta y cambiar de empresa; va fuera del modal para que
 * su Escape no llegue también a este.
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
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const [today] = useState(() => todayIso())
  const { control, register, handleSubmit, setError, setValue, clearErrors, formState: { errors, isDirty } } =
    useForm<MovementFormValues, unknown, MovementFormOutput>({
      resolver: zodResolver(movementSchema({ today })), defaultValues: { ...movementFormDefaults(today), ...initial },
    })
  const [type, method, amount] = useWatch({ control, name: ['type', 'method', 'amount'] })
  const transfer = type === 'INTERNAL_TRANSFER'
  const needsReference = !transfer && METHODS_WITH_REFERENCE.includes(method)
  const idempotency = useIdempotencyKey()
  const [create] = useCreateMovementMutation()
  const accounts = useGetMoneyAccountsQuery({ companyId })
  const accountOptions = [
    { value: '', label: accounts.isLoading ? 'Cargando cuentas…' : 'Seleccionar cuenta' },
    ...(accounts.data ?? []).filter((a) => a.active).map((a) => ({ value: a.id, label: a.name })),
  ]
  /** Con `retry` no se sabe si se registró: solo cabe repetir ese mismo cuerpo. */
  const [notice, setNotice] = useState<{ text: string; retry?: CreateMovementRequest } | null>(null)
  const uncertain = notice?.retry !== undefined

  useEffect(() => {
    onDirty(isDirty)
    return () => onDirty(false)
  }, [isDirty, onDirty])

  function changeType(next: MovementType) {
    setValue('type', next, { shouldDirty: true })
    setValue('category', MANUAL_CATEGORIES[next][0] ?? '', { shouldDirty: true })
    // Las reglas cambian con el tipo: los avisos del anterior ya no valen.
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
      // Tras un 504, otro fallo del reintento (503, red) tampoco aclara si el primero se registró.
      if (isUncertainWrite(error) || (uncertain && !rejected)) {
        setNotice({ text: UNCERTAIN, retry: body })
        return
      }
      if (isApiError(error) && error.status === 400) idempotency.rejected()
      const other = applyServerErrors(error, setError, visibleFields(body.type))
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
              <Button variant="link" onClick={() => void submit(notice.retry as CreateMovementRequest)} disabled={saving}>Reintentar</Button>
            )}
          </Alert>
        )}
        {accounts.error && !accounts.data && (
          <Alert variant="error">
            <p>No se pudieron cargar las cuentas. {getErrorMessage(accounts.error)}</p>
            <Button variant="link" onClick={() => void accounts.refetch()} disabled={accounts.isFetching}>Reintentar</Button>
          </Alert>
        )}
      </FormNotice>
      <fieldset className={styles.grid} disabled={uncertain} aria-label={NEW_TITLE}>
        <Controller control={control} name="type" render={({ field }) => (
          <SelectField label="Tipo" options={TYPE_OPTIONS} name={field.name} ref={field.ref} value={field.value} onBlur={field.onBlur}
            error={errors.type?.message} onChange={(event) => changeType(event.target.value as MovementType)} />
        )} />
        <TextField label="Fecha" type="date" required max={today} error={errors.date?.message} {...register('date')} />
        {!transfer && (
          <SelectField label="Categoría" required options={MANUAL_CATEGORIES[type].map((value) => ({ value, label: value }))}
            error={errors.category?.message} {...register('category')} />
        )}
        <TextField label="Concepto" required maxLength={CONCEPT_MAX} autoComplete="off" error={errors.concept?.message} {...register('concept')} />
        {!transfer && (
          <SelectField label="Medio de pago" options={METHOD_OPTIONS} error={errors.method?.message}
            {...register('method', { onChange: () => clearErrors('reference') })} />
        )}
        <SelectField label={type === 'INCOME' ? 'Cuenta de destino' : 'Cuenta de origen'} required options={accountOptions}
          error={errors.account?.message}
          // Cambiar el origen puede resolver el "Selecciona una cuenta diferente." del destino.
          {...register('account', { onChange: () => clearErrors('destinationAccount') })} />
        {transfer && (
          <SelectField label="Cuenta de destino" required options={accountOptions} error={errors.destinationAccount?.message}
            {...register('destinationAccount')} />
        )}
        {!transfer && (
          <TextField label="Persona o entidad" maxLength={PARTY_MAX} autoComplete="off" error={errors.party?.message} {...register('party')} />
        )}
        {(transfer || takesReference(method)) && (
          <TextField label="Referencia bancaria" required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
            hint={needsReference ? 'Número de la transferencia o del cheque.' : undefined} error={errors.reference?.message} {...register('reference')} />
        )}
        <Controller control={control} name="amount" render={({ field, fieldState }) => (
          <MoneyInput label="Importe (RD$)" showPrefix={false} required allowEmpty value={field.value} onChange={field.onChange}
            onBlur={field.onBlur} name={field.name} ref={field.ref} error={fieldState.error?.message} />
        )} />
        <TextAreaField label="Observaciones" rows={3} maxLength={NOTES_MAX} error={errors.notes?.message} {...register('notes')} />
      </fieldset>
      <p className={styles.summary} aria-live="polite">
        Importe: {formatMoney(amount || '0.00')}{transfer && ' · Sin efecto en el flujo neto'}
      </p>
      <Actions>
        <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Registrando…" disabled={uncertain}>{SUBMIT_LABEL}</Button>
      </Actions>
    </form>
  )
}
