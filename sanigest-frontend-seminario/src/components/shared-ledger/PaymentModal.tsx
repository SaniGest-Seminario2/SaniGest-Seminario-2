import { zodResolver } from '@hookform/resolvers/zod'
import { useEffect, useState, type ComponentType } from 'react'
import { Controller, useForm, useWatch, type Control, type UseFormSetValue } from 'react-hook-form'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { StrongText } from '@/components/common/StrongText'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { formatBusinessDate, todayIso } from '@/shared/lib/businessDate'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Actions, Alert, Button, CheckboxField, Modal, MoneyInput, SelectField, Spinner, TextAreaField, TextField } from '@/components/ui'
import { AccountField } from './AccountField'
import {
  AMOUNT_OVER_BALANCE, balanceAfter, isOnlyWithheld, ledgerPaymentSchema, NOTES_MAX, PAYMENT_FORM_FIELDS, paymentFormDefaults, receivedOf,
  REFERENCE_MAX, toLedgerPaymentFields, type LedgerPaymentMessages, type PaymentFormOutput, type PaymentFormValues, type WithholdingLimits,
} from '@/schemas/sharedLedger'
import {
  METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, takesReference, type LedgerPaymentFields, type PaymentStatus,
  type IsrConcept,
} from '@/types/sharedLedger'
import { WithholdingFields } from './WithholdingFields'
import type { WithholdingBases, WithholdingValues } from '@/services/shared-ledger/withholding'
import styles from './Ledger.module.css'
import { CUSTOMER_WITHHELD, CUSTOMER_WITHHELD_HINT, ONLY_WITHHELD } from '@/constants/sharedLedger'

const t = translator('ledger')
const common = translator('common')
const doc = translator('documents')

const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))

/** What the modal needs from the account, whether it is an invoice or a purchase. */
export type LedgerAccount = {
  /** `FAC-000123` or `CMP-000123`. */
  number: string
  /** Customer or supplier. */
  party: string
  balance: string
  /** The payment's minimum date: the invoice's issue date or the purchase's document date. */
  minDate: string
  version: number
  paymentStatus: PaymentStatus
  withholding: AccountWithholding
}

/** What is left to withhold and, in a supplier payment, what guides the choice. */
export type AccountWithholding =
  | (WithholdingLimits & { by: 'customer' })
  | (WithholdingLimits & {
    by: 'company'; usedIsrConcept: IsrConcept | null; supplierTaxId: string | null; ncf: string | null
    /** The bases that correspond to a payment of that amount. */
    propose: (amount: string) => WithholdingBases
  })

/** The module's own texts (collection or payment). */
export type PaymentModalTexts = {
  /** Title of the modal and of the button: "Registrar cobro" or "Registrar pago". */
  title: string
  /** "Saldo después del cobro". */
  afterLabel: string
  /** 409 with the account still open. */
  changed: string
  /** 409 with the account already paid. */
  alreadyPaid: string
  /** 504: it may have been recorded. */
  uncertain: string
  /** The date's help text, with the minimum already formatted. */
  dateHint: (minDate: string) => string
  messages: LedgerPaymentMessages
}

type QueryState<D> = {
  data?: D
  error?: unknown
  isFetching: boolean
  /** Reads the account again; it resolves with the new record (or without data if it failed). */
  refetch: () => PromiseLike<{ data?: D }>
}

type CreateResult = { data?: { payment: { number: string } }; error?: unknown }

/** The module: how to read the account, how to build the body and how to record it. */
export type PaymentModalConfig<D, B> = {
  texts: PaymentModalTexts
  /** Hook: it is always called in the same order, like any hook. */
  useAccount: (id: string) => QueryState<D>
  describe: (account: D) => LedgerAccount
  toRequest: (fields: LedgerPaymentFields, version: number) => B
  /** Hook that returns the recording function. */
  useCreate: () => (id: string, body: B, idempotencyKey: string) => PromiseLike<CreateResult>
  /** Notice that goes with cash: where that money goes. */
  CashNote?: ComponentType<{ paymentDate: string }>
}

type Props<D, B> = {
  config: PaymentModalConfig<D, B>
  /** `null` = closed. */
  accountId: string | null
  onClose: () => void
  /** After recording, with the receipt's number. */
  onRegistered: (number: string) => void
  /** The modal closed because, when it was read again after a 409, the account was already paid. */
  onAlreadyPaid: () => void
}

/**
 * "Registrar cobro" or "Registrar pago": accessible modal (`Modal` provides the focus trap, Escape and the return of
 * the focus).
 * It reads the account to know the balance, the minimum date and the version. The body is mounted on each opening:
 * one `Idempotency-Key` per opening, which is kept when retrying after a 504; a 409 renews it.
 */
export function PaymentModal<D, B>({ config, accountId, onClose, onRegistered, onAlreadyPaid }: Props<D, B>) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={accountId !== null} title={config.texts.title} onClose={onClose} busy={busy}>
      {accountId !== null && (
        <PaymentBody config={config} accountId={accountId} onClose={onClose} onRegistered={onRegistered} onAlreadyPaid={onAlreadyPaid}
          onBusy={setBusy} />
      )}
    </Modal>
  )
}

type BodyProps<D, B> = Omit<Props<D, B>, 'accountId'> & { accountId: string; onBusy: (busy: boolean) => void }

function PaymentBody<D, B>({ config, accountId, ...rest }: BodyProps<D, B>) {
  const { data, error, refetch, isFetching } = config.useAccount(accountId)
  if (data) {
    return <PaymentForm config={config} accountId={accountId} data={data} refetch={refetch} refreshing={isFetching} {...rest} />
  }
  if (error) {
    return (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
      </Alert>
    )
  }
  return <Spinner />
}

type FormProps<D, B> = BodyProps<D, B> & { data: D; refetch: QueryState<D>['refetch']; refreshing: boolean }

function PaymentForm<D, B>({ config, accountId, data, refetch, refreshing, onClose, onRegistered, onAlreadyPaid, onBusy }: FormProps<D, B>) {
  const { texts, CashNote } = config
  const ledgerAccount = config.describe(data)
  const [today] = useState(() => todayIso())
  const { control, register, handleSubmit, setError, setValue, trigger, getValues, formState: { errors } } = useForm<PaymentFormValues, unknown, PaymentFormOutput>({
    resolver: zodResolver(ledgerPaymentSchema({ balance: ledgerAccount.balance, minDate: ledgerAccount.minDate, today, withholding: ledgerAccount.withholding }, texts.messages)),
    defaultValues: paymentFormDefaults({ balance: ledgerAccount.balance, today }),
    mode: 'onChange',
  })
  const [amount, method, paymentDate, withholds, isrWithheld, itbisWithheld] = useWatch({
    control, name: ['amount', 'method', 'paymentDate', 'withholds', 'isrWithheld', 'itbisWithheld'],
  })
  const byCustomer = { amount, withholds, isrWithheld, itbisWithheld }
  const onlyWithheld = isOnlyWithheld(byCustomer)
  const accountWithholding = ledgerAccount.withholding
  const canWithhold = toCents(accountWithholding.isr) > 0n || toCents(accountWithholding.itbis) > 0n
  const after = balanceAfter(ledgerAccount.balance, amount)
  const idempotency = useIdempotencyKey()
  const create = config.useCreate()
  const [notice, setNotice] = useState<{ text: string; retry?: B } | null>(null)
  const paid = ledgerAccount.paymentStatus === 'PAID'
  // With the new balance (after a 409) the typed amount is kept, but it is validated again against that balance.
  useEffect(() => {
    if (getValues('amount') !== '') void trigger('amount')
  }, [ledgerAccount.balance, getValues, trigger])

  async function send(body: B) {
    const key = idempotency.keyFor(body)
    onBusy(true)
    try {
      const result = await create(accountId, body, key)
      if (result.data) {
        onBusy(false)
        onRegistered(result.data.payment.number)
        onClose()
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) {
        setNotice({ text: texts.uncertain, retry: body })
      } else if (isApiError(failure) && failure.status === 409) {
        // It is already another attempt: the previous key stayed associated with the rejection.
        idempotency.renew()
        setNotice({ text: texts.changed })
        const { data: fresh } = await refetch()
        if (fresh && config.describe(fresh).paymentStatus === 'PAID') {
          onClose()
          onAlreadyPaid()
        }
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        setNotice(null)
        const other = applyServerErrors(failure, setError, PAYMENT_FORM_FIELDS)
        if (other) setNotice({ text: other })
      }
    } finally {
      onBusy(false)
    }
  }

  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => submit(config.toRequest(toLedgerPaymentFields(values), ledgerAccount.version)))
  const needsReference = !onlyWithheld && METHODS_WITH_REFERENCE.includes(method)

  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate className={styles.paymentForm}>
      <p className={styles.paymentInvoice}>
        <strong>{ledgerAccount.number}</strong> · {ledgerAccount.party}<br />
        <StrongText>{t('accountBalance', { amount: formatMoney(ledgerAccount.balance) })}</StrongText>
      </p>
      {paid && <Alert variant="info">{texts.alreadyPaid}</Alert>}
      {notice && (
        <Alert variant={notice.text === texts.changed ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry !== undefined && (
            <Button variant="link" onClick={() => void submit(notice.retry as B)} disabled={saving}>{common('retry')}</Button>
          )}
        </Alert>
      )}
      <div className={styles.amountRow}>
        <Controller control={control} name="amount" render={({ field, fieldState }) => (
          <MoneyInput label={t('amount')} required allowEmpty value={field.value} onChange={field.onChange} onBlur={field.onBlur}
            name={field.name} ref={field.ref} error={fieldState.error?.message} disabled={paid} />
        )} />
        <Button variant="link" disabled={paid}
          onClick={() => setValue('amount', ledgerAccount.balance, { shouldValidate: true, shouldDirty: true })}>{t('fullBalance')}</Button>
      </div>
      <p className={after?.negative ? styles.afterError : styles.after} aria-live="polite">
        {texts.afterLabel}: <strong>{after ? formatMoney(after.value) : '—'}</strong>
      </p>
      <TextField label={doc('date')} type="date" required min={ledgerAccount.minDate} max={today} disabled={paid}
        hint={texts.dateHint(formatBusinessDate(ledgerAccount.minDate))} error={errors.paymentDate?.message} {...register('paymentDate')} />
      {canWithhold && accountWithholding.by === 'company' && (
        <WithholdingFields control={control as unknown as Control<WithholdingValues>} setValue={setValue as unknown as UseFormSetValue<WithholdingValues>}
          date={paymentDate} amount={amount} proposed={accountWithholding.propose(amount)} available={accountWithholding} usedIsrConcept={accountWithholding.usedIsrConcept}
          supplierTaxId={accountWithholding.supplierTaxId} ncf={accountWithholding.ncf} disabled={paid} />
      )}
      {canWithhold && accountWithholding.by === 'customer' && (
        <div className={styles.withholding}>
          <CheckboxField label={CUSTOMER_WITHHELD} hint={CUSTOMER_WITHHELD_HINT} disabled={paid} {...register('withholds')} />
          {withholds && (
            <>
              <div className={styles.withholdingGrid}>
                <Controller control={control} name="isrWithheld" render={({ field, fieldState }) => (
                  <MoneyInput label={doc('isrWithheld')} {...field} error={fieldState.error?.message} />
                )} />
                <Controller control={control} name="itbisWithheld" render={({ field, fieldState }) => (
                  <MoneyInput label={doc('itbisWithheld')} {...field} error={fieldState.error?.message} />
                )} />
              </div>
              <p className={styles.after} aria-live="polite">
                {onlyWithheld ? ONLY_WITHHELD : <StrongText>{t('moneyIn', { amount: formatMoney(receivedOf(byCustomer)) })}</StrongText>}
              </p>
            </>
          )}
        </div>
      )}
      {!onlyWithheld && (
        <>
          <SelectField label={doc('methodLabel')} required options={METHOD_OPTIONS} disabled={paid} error={errors.method?.message} {...register('method')} />
          <Controller control={control} name="account" render={({ field, fieldState }) => (
            <AccountField method={method} {...field} disabled={paid} error={fieldState.error?.message}
              onSuggest={(id) => setValue('account', id, { shouldValidate: id !== '' })} />
          )} />
          {method === 'CASH' && CashNote && <CashNote paymentDate={paymentDate} />}
        </>
      )}
      {(onlyWithheld || takesReference(method)) && (
        <TextField label={doc('reference')} placeholder={doc('referencePlaceholder')} required={needsReference} maxLength={REFERENCE_MAX} disabled={paid} autoComplete="off"
          hint={needsReference ? doc('referenceHint') : onlyWithheld ? t('certificateHint') : undefined} error={errors.reference?.message} {...register('reference')} />
      )}
      <TextAreaField label={t('notes')} placeholder={t('notesPlaceholder')} maxLength={NOTES_MAX} rows={3} disabled={paid} error={errors.notes?.message} {...register('notes')} />
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={common('recording')}
          disabled={paid || refreshing || errors.amount?.message === AMOUNT_OVER_BALANCE || after?.negative === true}>
          {texts.title}
        </Button>
      </Actions>
    </form>
  )
}
