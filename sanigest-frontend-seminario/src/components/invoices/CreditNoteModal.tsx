import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { SerialsField } from '@/components/inventory/SerialsField'
import { AccountField } from '@/components/shared-ledger/AccountField'
import { addedTaxes, hasAddedTaxes } from '@/services/shared-ledger/addedTaxes'
import { REFERENCE_MAX } from '@/schemas/sharedLedger'
import { METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, takesReference } from '@/types/sharedLedger'
import { isApiError, isUncertainWrite } from '@/errors/apiError'
import { applyServerErrors } from '@/errors/applyServerErrors'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { translator } from '@/shared/i18n'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, CheckboxField, Modal, SelectField, Spinner, TextAreaField, TextField } from '@/components/ui'
import { useCreateCreditNoteMutation, useGetCreditNotesQuery, useGetInvoiceQuery } from '@/apis/invoices/invoicesApi'
import {
  creditedQuantity, creditNoteSchema, creditPreview, excludesItbis, hasItbis, NOTHING_TO_CREDIT, quantitiesLeft, REASON_MAX, serialsLeft, toCreditNoteRequest,
  type CreateCreditNoteRequest, type CreditNote, type CreditNoteFormValues,
} from '@/services/invoices/creditNotes'
import type { InvoiceDetail } from '@/types/invoices'
import styles from './CreditNotes.module.css'
import { ownUnitQuantity } from '@/services/products/units'
import { RESTOCK_LABEL, CREDIT_NOTE_CHANGED as CHANGED, CREDIT_NOTE_UNCERTAIN as UNCERTAIN, WITHOUT_ITBIS, NOTHING_LEFT } from '@/constants/invoices'

const t = translator('invoices')
const common = translator('common')
const doc = translator('documents')

const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))

type Props = { invoice: InvoiceDetail; onIssued: (note: CreditNote) => void }

/** Issues a credit note, full or partial, by quantities of each line. It is mounted on each opening. */
export function CreditNoteModal({ open, onClose, ...props }: Props & { open: boolean; onClose: () => void }) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={t('creditNoteFor', { number: props.invoice.number })} onClose={onClose} busy={busy} wide>
      {open && <CreditNoteLoader {...props} onClose={onClose} onBusy={setBusy} />}
    </Modal>
  )
}

type BodyProps = Props & { onClose: () => void; onBusy: (busy: boolean) => void }

function CreditNoteLoader(props: BodyProps) {
  const { companyId, id, credited } = props.invoice
  // With nothing credited there are no notes to read.
  const { data, error, refetch } = useGetCreditNotesQuery({ companyId, id }, { skip: toCents(credited) === 0n })
  if (toCents(credited) === 0n) return <CreditNoteForm {...props} notes={NO_NOTES} />
  if (data) return <CreditNoteForm {...props} notes={data} />
  if (!error) return <Spinner />
  return (
    <Alert variant="error">
      <p>{t('notesFailed')}</p>
      <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
    </Alert>
  )
}
const NO_NOTES: readonly CreditNote[] = []

function CreditNoteForm({ invoice, notes, onClose, onIssued, onBusy }: BodyProps & { notes: readonly CreditNote[] }) {
  const key = { companyId: invoice.companyId, id: invoice.id }
  const left = useMemo(() => quantitiesLeft(invoice.lines, notes), [invoice.lines, notes])
  const serials = useMemo(() => serialsLeft(invoice.lines, notes), [invoice.lines, notes])
  const { refetch } = useGetInvoiceQuery(key)
  const [create] = useCreateCreditNoteMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<{ text: string; retry?: CreateCreditNoteRequest } | null>(null)
  const { control, register, handleSubmit, setError, setValue, clearErrors, formState: { errors } } = useForm<CreditNoteFormValues>({
    resolver: zodResolver(creditNoteSchema(invoice, left)),
    defaultValues: {
      lines: invoice.lines.map(() => ({ quantity: '', serials: [] })), reason: '', restock: true,
      refundMethod: 'CASH', refundAccount: '', refundReference: '',
    },
    mode: 'onTouched',
  })
  const [lines, method] = useWatch({ control, name: ['lines', 'refundMethod'] })
  const { totals, taxes, applied, refund } = creditPreview(invoice, left, lines.map((line) => line.quantity))
  const refunds = toCents(refund) > 0n
  const hasProducts = invoice.lines.some((line, index) => line.productType === 'PRODUCT' && left[index] !== '0')
  const needsReference = METHODS_WITH_REFERENCE.includes(method)

  async function send(body: CreateCreditNoteRequest) {
    onBusy(true)
    try {
      const result = await create({ ...key, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onBusy(false)
        onIssued(result.data)
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) {
        setNotice({ text: UNCERTAIN, retry: body })
      } else if (isApiError(failure) && failure.status === 409) {
        idempotency.renew()
        setNotice({ text: CHANGED })
        void refetch()
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        // The server numbers the lines sent; the form, those of the invoice.
        const mapped = isApiError(failure) ? {
          ...failure,
          fieldErrors: Object.fromEntries(Object.entries(failure.fieldErrors).map(([field, message]) => [
            field.replace(/^lines\.(\d+)\./, (all, count: string) => (body.lines[Number(count)] ? `lines.${body.lines[Number(count)].line}.` : all)), message])),
        } : failure
        const other = applyServerErrors(mapped, setError, [
          ...invoice.lines.flatMap((_, index) => [`lines.${index}.quantity`, `lines.${index}.serials`] as const), 'reason', 'refundMethod', 'refundAccount', 'refundReference',
        ])
        setNotice(other ? { text: other } : null)
      }
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)
  const onSubmit = handleSubmit((values) => {
    const body = toCreditNoteRequest(invoice, left, values)
    if (body.lines.length === 0) {
      setNotice({ text: NOTHING_TO_CREDIT })
      return undefined
    }
    setNotice(null)
    return submit(body)
  })

  // A late note does not return the ITBIS: the invoice may be left with a total and with nothing to credit.
  if (left.every((quantity) => quantity === '0')) {
    return <><Alert variant="info">{NOTHING_LEFT}</Alert><Actions><Button variant="secondary" onClick={onClose}>{common('close')}</Button></Actions></>
  }
  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate className={styles.form}>
      {notice && (
        <Alert variant={notice.text === CHANGED ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateCreditNoteRequest)}>{common('retry')}</Button>}
        </Alert>
      )}
      {excludesItbis(invoice) && hasItbis(invoice.lines) && <Alert variant="info">{WITHOUT_ITBIS}</Alert>}
      <div className={styles.linesHeader}>
        <p>{t('creditPrompt')}</p>
        <Button variant="link" onClick={() => left.forEach((quantity, index) => {
          setValue(`lines.${index}.serials`, serials[index])
          setValue(`lines.${index}.quantity`, quantity === '0' ? '' : quantity, { shouldValidate: true, shouldDirty: true })
        })}>{t('creditAll')}</Button>
      </div>
      {invoice.lines.map((line, index) => (serials[index].length > 0 ? (
        <SerialsField key={index} label={t('creditedSerials', { name: line.productName })} value={lines[index].serials} options={serials[index]} quantity={ownUnitQuantity({ quantity: left[index], unitFactor: line.unitFactor }) ?? left[index]}
          error={errors.lines?.[index]?.serials?.message ?? errors.lines?.[index]?.quantity?.message}
          onChange={(chosen) => {
            clearErrors(`lines.${index}`)
            setValue(`lines.${index}.serials`, chosen)
            setValue(`lines.${index}.quantity`, chosen.length === 0 ? '' : creditedQuantity(chosen.length, line, left[index]), { shouldValidate: true, shouldDirty: true })
          }} />
      ) : (
        <TextField key={index} label={line.productName} inputMode="decimal" autoComplete="off" disabled={left[index] === '0'} placeholder="0"
          hint={left[index] === '0' ? t('fullyCredited') : t('leftToCredit', { left: formatQuantity(left[index]), total: formatQuantity(line.quantity), price: formatMoney(line.unitPrice) })}
          error={errors.lines?.[index]?.quantity?.message} {...register(`lines.${index}.quantity`)} />
      )))}
      <TextAreaField label={doc('reason')} required maxLength={REASON_MAX} rows={2} placeholder={t('reasonPlaceholder')}
        error={errors.reason?.message} {...register('reason')} />
      {hasProducts && <CheckboxField label={RESTOCK_LABEL} {...register('restock')} />}
      <dl className={styles.preview} aria-label={t('noteSummary')} aria-live="polite">
        <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
        {hasAddedTaxes(taxes) && <div><dt>{t('tipAndTaxes')}</dt><dd>{formatMoney(addedTaxes(taxes))}</dd></div>}
        <div className={styles.total}><dt>{doc('noteTotal')}</dt><dd>{formatMoney(totals.total)}</dd></div>
        <div><dt>{t('reducesBalance')}</dt><dd>{formatMoney(applied)}</dd></div>
        <div><dt>{t('returnedToCustomer')}</dt><dd>{formatMoney(refund)}</dd></div>
      </dl>
      {refunds && (
        <fieldset className={styles.refund}>
          <legend>{doc('refund')}</legend>
          <SelectField label={t('method')} required options={METHOD_OPTIONS} error={errors.refundMethod?.message} {...register('refundMethod')} />
          <Controller control={control} name="refundAccount" render={({ field, fieldState }) => (
            <AccountField method={method} {...field} error={fieldState.error?.message}
              onSuggest={(id) => setValue('refundAccount', id, { shouldValidate: id !== '' })} />
          )} />
          {takesReference(method) && (
            <TextField label={t('reference')} required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
              hint={needsReference ? doc('referenceHint') : undefined} error={errors.refundReference?.message}
              {...register('refundReference')} />
          )}
        </fieldset>
      )}
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={t('issuing')}>{t('issueNote')}</Button>
      </Actions>
    </form>
  )
}
