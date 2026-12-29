import { zodResolver } from '@hookform/resolvers/zod'
import { useMemo, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { AccountField } from '@/features/shared-ledger/AccountField'
import { addedTaxes, hasAddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { REFERENCE_MAX } from '@/features/shared-ledger/model/schemas'
import { METHODS_WITH_REFERENCE, PAYMENT_METHOD_LABELS, PAYMENT_METHODS, takesReference } from '@/features/shared-ledger/model/types'
import { isApiError, isUncertainWrite } from '@/shared/api'
import { applyServerErrors } from '@/shared/forms/applyServerErrors'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { formatQuantity } from '@/shared/lib/quantity'
import { Actions, Alert, Button, CheckboxField, Modal, SelectField, Spinner, TextAreaField, TextField } from '@/shared/ui'
import { useCreateCreditNoteMutation, useGetCreditNotesQuery, useGetInvoiceQuery } from './api/invoicesApi'
import {
  creditNoteSchema, creditPreview, excludesItbis, hasItbis, ITBIS_DAYS, NOTHING_TO_CREDIT, quantitiesLeft, REASON_MAX, toCreditNoteRequest,
  type CreateCreditNoteRequest, type CreditNote, type CreditNoteFormValues,
} from './model/creditNotes'
import type { InvoiceDetail } from './model/types'
import styles from './CreditNotes.module.css'

export const CREDIT_NOTE_TITLE = 'Nota de crédito'
export const RESTOCK_LABEL = 'La mercancía vuelve al inventario'
export const CHANGED = 'La factura cambió. Revisa los datos y vuelve a emitir la nota.'
export const UNCERTAIN = 'No se pudo confirmar si la nota se emitió. Reintenta: no se duplicará.'
export const WITHOUT_ITBIS =
  `La factura tiene más de ${ITBIS_DAYS} días: la nota devuelve solo el precio, sin el ITBIS, como exige la DGII.`
export const NOTHING_LEFT = 'Ya se acreditaron todos los artículos de esta factura.'

const METHOD_OPTIONS = PAYMENT_METHODS.map((value) => ({ value, label: PAYMENT_METHOD_LABELS[value] }))

type Props = { invoice: InvoiceDetail; onIssued: (note: CreditNote) => void }

/** Emite una nota de crédito, total o parcial, por cantidades de cada línea. Se monta en cada apertura. */
export function CreditNoteModal({ open, onClose, ...props }: Props & { open: boolean; onClose: () => void }) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={open} title={`${CREDIT_NOTE_TITLE} · ${props.invoice.number}`} onClose={onClose} busy={busy} wide>
      {open && <Body {...props} onClose={onClose} onBusy={setBusy} />}
    </Modal>
  )
}

type BodyProps = Props & { onClose: () => void; onBusy: (busy: boolean) => void }

function Body(props: BodyProps) {
  const { companyId, id, credited } = props.invoice
  // Sin nada acreditado no hay notas que leer.
  const { data, error, refetch } = useGetCreditNotesQuery({ companyId, id }, { skip: toCents(credited) === 0n })
  if (toCents(credited) === 0n) return <Form {...props} notes={NO_NOTES} />
  if (data) return <Form {...props} notes={data} />
  if (!error) return <Spinner />
  return (
    <Alert variant="error">
      <p>No se pudieron cargar las notas anteriores.</p>
      <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
    </Alert>
  )
}
const NO_NOTES: readonly CreditNote[] = []

function Form({ invoice, notes, onClose, onIssued, onBusy }: BodyProps & { notes: readonly CreditNote[] }) {
  const key = { companyId: invoice.companyId, id: invoice.id }
  const left = useMemo(() => quantitiesLeft(invoice.lines, notes), [invoice.lines, notes])
  const { refetch } = useGetInvoiceQuery(key)
  const [create] = useCreateCreditNoteMutation()
  const idempotency = useIdempotencyKey()
  const [notice, setNotice] = useState<{ text: string; retry?: CreateCreditNoteRequest } | null>(null)
  const { control, register, handleSubmit, setError, setValue, formState: { errors } } = useForm<CreditNoteFormValues>({
    resolver: zodResolver(creditNoteSchema(invoice, left)),
    defaultValues: {
      lines: invoice.lines.map(() => ({ quantity: '' })), reason: '', restock: true,
      refundMethod: 'CASH', refundAccount: '', refundReference: '',
    },
    mode: 'onTouched',
  })
  const [lines, method] = useWatch({ control, name: ['lines', 'refundMethod'] })
  const { totals, taxes, applied, refund } = creditPreview(invoice, left, lines.map((l) => l.quantity))
  const refunds = toCents(refund) > 0n
  const hasProducts = invoice.lines.some((l, i) => l.productType === 'PRODUCT' && left[i] !== '0')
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
        // El servidor numera las líneas enviadas; el formulario, las de la factura.
        const mapped = isApiError(failure) ? {
          ...failure,
          fieldErrors: Object.fromEntries(Object.entries(failure.fieldErrors).map(([field, message]) => [
            field.replace(/^lines\.(\d+)\./, (all, n: string) => (body.lines[Number(n)] ? `lines.${body.lines[Number(n)].line}.` : all)), message])),
        } : failure
        const other = applyServerErrors(mapped, setError, [
          ...invoice.lines.map((_, i) => `lines.${i}.quantity` as const), 'reason', 'refundMethod', 'refundAccount', 'refundReference',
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

  // Una nota tardía no devuelve el ITBIS: la factura puede quedar con total y sin nada que acreditar.
  if (left.every((quantity) => quantity === '0')) {
    return <><Alert variant="info">{NOTHING_LEFT}</Alert><Actions><Button variant="secondary" onClick={onClose}>Cerrar</Button></Actions></>
  }
  return (
    <form onSubmit={(event) => void onSubmit(event)} noValidate className={styles.form}>
      {notice && (
        <Alert variant={notice.text === CHANGED ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateCreditNoteRequest)}>Reintentar</Button>}
        </Alert>
      )}
      {excludesItbis(invoice) && hasItbis(invoice.lines) && <Alert variant="info">{WITHOUT_ITBIS}</Alert>}
      <div className={styles.linesHeader}>
        <p>Indica cuánto se acredita de cada línea.</p>
        <Button variant="link" onClick={() => left.forEach((quantity, i) =>
          setValue(`lines.${i}.quantity`, quantity === '0' ? '' : quantity, { shouldValidate: true, shouldDirty: true }))}>Acreditar todo</Button>
      </div>
      {invoice.lines.map((line, i) => (
        <TextField key={i} label={line.productName} inputMode="decimal" autoComplete="off" disabled={left[i] === '0'} placeholder="0"
          hint={left[i] === '0' ? 'Ya se acreditó completa.' : `Quedan ${formatQuantity(left[i])} de ${formatQuantity(line.quantity)} · ${formatMoney(line.unitPrice)} c/u`}
          error={errors.lines?.[i]?.quantity?.message} {...register(`lines.${i}.quantity`)} />
      ))}
      <TextAreaField label="Motivo" required maxLength={REASON_MAX} rows={2} placeholder="Ej.: mercancía defectuosa"
        error={errors.reason?.message} {...register('reason')} />
      {hasProducts && <CheckboxField label={RESTOCK_LABEL} {...register('restock')} />}
      <dl className={styles.preview} aria-label="Resumen de la nota" aria-live="polite">
        <div><dt>ITBIS</dt><dd>{formatMoney(totals.itbis)}</dd></div>
        {hasAddedTaxes(taxes) && <div><dt>Propina y otros impuestos</dt><dd>{formatMoney(addedTaxes(taxes))}</dd></div>}
        <div className={styles.total}><dt>Total de la nota</dt><dd>{formatMoney(totals.total)}</dd></div>
        <div><dt>Baja el saldo pendiente</dt><dd>{formatMoney(applied)}</dd></div>
        <div><dt>Se devuelve al cliente</dt><dd>{formatMoney(refund)}</dd></div>
      </dl>
      {refunds && (
        <fieldset className={styles.refund}>
          <legend>Devolución del dinero</legend>
          <SelectField label="Método" required options={METHOD_OPTIONS} error={errors.refundMethod?.message} {...register('refundMethod')} />
          <Controller control={control} name="refundAccount" render={({ field, fieldState }) => (
            <AccountField method={method} {...field} error={fieldState.error?.message}
              onSuggest={(id) => setValue('refundAccount', id, { shouldValidate: id !== '' })} />
          )} />
          {takesReference(method) && (
            <TextField label="Referencia" required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off"
              hint={needsReference ? 'Número de la transferencia o del cheque.' : undefined} error={errors.refundReference?.message}
              {...register('refundReference')} />
          )}
        </fieldset>
      )}
      <Actions>
        <Button variant="secondary" onClick={onClose} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Emitiendo…">Emitir nota de crédito</Button>
      </Actions>
    </form>
  )
}
