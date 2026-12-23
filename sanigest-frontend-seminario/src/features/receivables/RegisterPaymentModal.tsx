import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { formatMoney } from '@/shared/lib/money'
import { Actions, Alert, Button, Modal, MoneyInput, SelectField, Spinner, TextAreaField, TextField } from '@/shared/ui'
import { useCreatePaymentMutation, useGetReceivableQuery } from './api/receivablesApi'
import {
  AMOUNT_OVER_BALANCE, balanceAfter, NOTES_MAX, PAYMENT_FORM_FIELDS, paymentFormDefaults, paymentSchema, REFERENCE_MAX,
  toPaymentRequest, type PaymentFormOutput, type PaymentFormValues,
} from './model/schemas'
import { METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, type CreatePaymentRequest, type ReceivableDetail } from './model/types'
import styles from './Receivables.module.css'

export const CHANGED = 'La factura cambió; revisa el saldo.'
export const ALREADY_PAID = 'Esta factura ya está pagada.'
export const UNCERTAIN = 'No sabemos si el cobro se registró: el servidor tardó demasiado en responder. Reintenta: con la misma clave no se duplica.'
const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))

type Props = {
  /** `null` = cerrado. */
  invoiceId: string | null
  onClose: () => void
  /** Tras el registro, con el número del recibo. */
  onRegistered: (receiptNumber: string) => void
  /** El modal se cerró porque, al releerla tras un 409, la factura ya estaba pagada. */
  onAlreadyPaid: () => void
}

/**
 * "Registrar cobro": modal accesible (foco atrapado, Escape y devolución del foco los da `Modal`). Lee la cuenta para
 * conocer el saldo, la emisión y `invoiceVersion`. El cuerpo se monta en cada apertura: una `Idempotency-Key` por
 * apertura, que se conserva al reintentar tras un 504.
 */
export function RegisterPaymentModal({ invoiceId, onClose, onRegistered, onAlreadyPaid }: Props) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={invoiceId !== null} title="Registrar cobro" onClose={onClose} busy={busy}>
      {invoiceId !== null && <PaymentBody invoiceId={invoiceId} onClose={onClose} onRegistered={onRegistered} onAlreadyPaid={onAlreadyPaid} onBusy={setBusy} />}
    </Modal>
  )
}

function PaymentBody({ invoiceId, onClose, onRegistered, onAlreadyPaid, onBusy }: Omit<Props, 'invoiceId'> & { invoiceId: string; onBusy: (busy: boolean) => void }) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error, refetch, isFetching } = useGetReceivableQuery({ companyId, invoiceId })
  if (data) {
    return <PaymentForm receivable={data} refetch={refetch} refreshing={isFetching} onClose={onClose} onRegistered={onRegistered}
      onAlreadyPaid={onAlreadyPaid} onBusy={onBusy} />
  }
  if (error) {
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  }
  return <Spinner />
}

type FormProps = Omit<Props, 'invoiceId'> & {
  receivable: ReceivableDetail
  /** Relee la cuenta; resuelve con la ficha nueva (o sin datos si falló). */
  refetch: () => PromiseLike<{ data?: ReceivableDetail }>
  refreshing: boolean
  onBusy: (busy: boolean) => void
}

function PaymentForm({ receivable: r, refetch, refreshing, onClose, onRegistered, onAlreadyPaid, onBusy }: FormProps) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const [today] = useState(() => todayIso())
  const context = { balance: r.balance, issueDate: r.issueDate, today }
  const { control, register, handleSubmit, setError, setValue, trigger, getValues, formState: { errors } } = useForm<PaymentFormValues, unknown, PaymentFormOutput>({
    resolver: zodResolver(paymentSchema(context)),
    defaultValues: paymentFormDefaults({ balance: r.balance, today }),
    mode: 'onChange',
  })
  const [amount, method] = useWatch({ control, name: ['amount', 'method'] })
  const after = balanceAfter(r.balance, amount)
  const idempotency = useIdempotencyKey()
  const [createPayment] = useCreatePaymentMutation()
  const [notice, setNotice] = useState<{ text: string; retry?: CreatePaymentRequest } | null>(null)
  const paid = r.paymentStatus === 'PAID'
  // Con el saldo nuevo (tras un 409) el monto escrito se conserva, pero se revalida contra ese saldo.
  useEffect(() => {
    if (getValues('amount') !== '') void trigger('amount')
  }, [r.balance, getValues, trigger])

  async function send(body: CreatePaymentRequest) {
    const key = idempotency.keyFor(body)
    onBusy(true)
    try {
      const result = await createPayment({ companyId, invoiceId: r.invoiceId, body, idempotencyKey: key })
      if ('data' in result && result.data) {
        onBusy(false)
        onRegistered(result.data.payment.number)
        onClose()
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) {
        setNotice({ text: UNCERTAIN, retry: body })
      } else if (isApiError(failure) && failure.status === 409) {
        // Ya es otro intento: la clave anterior quedó asociada al rechazo.
        idempotency.renew()
        setNotice({ text: CHANGED })
        const { data: fresh } = await refetch()
        if (fresh?.paymentStatus === 'PAID') {
          onClose()
          onAlreadyPaid()
        }
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        setNotice(null)
        const rest = applyServerErrors(failure, setError, PAYMENT_FORM_FIELDS)
        if (rest) setNotice({ text: rest })
      }
    } finally {
      onBusy(false)
    }
  }

  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => submit(toPaymentRequest(values, r.invoiceVersion)))
  const needsReference = METHODS_WITH_REFERENCE.includes(method)

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate className={styles.paymentForm}>
      <p className={styles.paymentInvoice}>
        <strong>{r.invoiceNumber}</strong> · {r.customerName}<br />
        Saldo pendiente: <strong>{formatMoney(r.balance)}</strong>
      </p>
      {paid && <Alert variant="info">{ALREADY_PAID}</Alert>}
      {notice && (
        <Alert variant={notice.text === CHANGED ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" onClick={() => void submit(notice.retry as CreatePaymentRequest)} disabled={saving}>Reintentar</Button>}
        </Alert>
      )}
      <div className={styles.amountRow}>
        <Controller control={control} name="amount" render={({ field, fieldState }) => (
          <MoneyInput label="Monto" required allowEmpty value={field.value} onChange={field.onChange} onBlur={field.onBlur}
            name={field.name} ref={field.ref} error={fieldState.error?.message} disabled={paid} />
        )} />
        <Button variant="link" disabled={paid}
          onClick={() => setValue('amount', r.balance, { shouldValidate: true, shouldDirty: true })}>Saldo completo</Button>
      </div>
      <p className={after?.negative ? styles.afterError : styles.after} aria-live="polite">
        Saldo después del cobro: <strong>{after ? formatMoney(after.value) : '—'}</strong>
      </p>
      <TextField label="Fecha" type="date" required min={r.issueDate} max={today} disabled={paid}
        hint={`Entre la emisión (${formatBusinessDate(r.issueDate)}) y hoy.`} error={errors.paymentDate?.message} {...register('paymentDate')} />
      <SelectField label="Método" required options={METHOD_OPTIONS} disabled={paid} error={errors.method?.message} {...register('method')} />
      <TextField label="Referencia" required={needsReference} maxLength={REFERENCE_MAX} disabled={paid} autoComplete="off"
        hint={needsReference ? 'Número de la transferencia o del cheque.' : undefined} error={errors.reference?.message} {...register('reference')} />
      <TextAreaField label="Notas" maxLength={NOTES_MAX} rows={3} disabled={paid} error={errors.notes?.message} {...register('notes')} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Registrando…"
          disabled={paid || refreshing || errors.amount?.message === AMOUNT_OVER_BALANCE || after?.negative === true}>
          Registrar cobro
        </Button>
      </Actions>
    </form>
  )
}
