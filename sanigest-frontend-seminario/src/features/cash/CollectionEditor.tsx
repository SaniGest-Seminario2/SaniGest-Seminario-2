import { useRef, useState } from 'react'
import { useAppSelector } from '@/app/hooks'
import { selectActiveCompanyId } from '@/features/company/activeCompanySlice'
import { useGetReceivableQuery } from '@/features/receivables/api/receivablesApi'
import { AccountField } from '@/features/shared-ledger/AccountField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { useIdempotencyKey } from '@/shared/hooks/useIdempotencyKey'
import { useSingleSubmit } from '@/shared/hooks/useSingleSubmit'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, MoneyInput, Panel, SelectField, Spinner, TextAreaField, TextField } from '@/shared/ui'
import { useCreateCollectionMutation, useGetCurrentSessionQuery } from './api/cashApi'
import { MAX_TENDERS, NOTES_MAX, REFERENCE_MAX, toTenders, validateCollection, type TenderDraft } from './model/cashMath'
import { INVOICE_CHANGED, UNCERTAIN } from './model/texts'
import {
  TENDER_METHOD_LABELS, TENDER_METHODS, TENDERS_WITH_REFERENCE, type CashSession, type CreateCollectionRequest,
  type CreateCollectionResponse, type TenderMethod,
} from './model/types'
import styles from './Cash.module.css'

export const EDITOR_TITLE = 'Registrar cobro'
export const CONFIRM_COLLECTION = 'Confirmar cobro'
export const ADD_TENDER = '+ Agregar medio'
const METHOD_OPTIONS = TENDER_METHODS.map((value) => ({ value, label: TENDER_METHOD_LABELS[value] }))

type Line = TenderDraft & { key: number }
const emptyLine = (key: number): Line => ({ key, method: 'CASH', account: '', amount: '', reference: '' })

type Props = {
  invoiceId: string
  session: CashSession
  onCancel: () => void
  /** Tras el cobro, con la respuesta del servidor (el recibo). */
  onCollected: (result: CreateCollectionResponse) => void
  /** Al releerla tras un 409, la factura ya estaba pagada. */
  onAlreadyPaid: () => void
  /** Al releerlo tras un 409, el turno ya no estaba abierto. */
  onSessionClosed: () => void
}

/** `#editor-cobro` de la maqueta: varios medios de pago, cambio solo en efectivo y cálculo decimal exacto. */
export function CollectionEditor(props: Props) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { data, error, refetch, isFetching } = useGetReceivableQuery({ companyId, invoiceId: props.invoiceId }, { refetchOnMountOrArgChange: true })
  return (
    <Panel as="article" className={styles.panel} aria-labelledby="cash-editor-title">
      <h2 id="cash-editor-title">{EDITOR_TITLE}</h2>
      {data ? <EditorForm {...props} invoice={data} refreshing={isFetching} refetchInvoice={refetch} />
        : error ? (
          <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>Reintentar</Button></Alert>
        ) : <Spinner />}
    </Panel>
  )
}

type Invoice = NonNullable<ReturnType<typeof useGetReceivableQuery>['data']>
type FormProps = Props & { invoice: Invoice; refreshing: boolean; refetchInvoice: () => PromiseLike<{ data?: Invoice }> }

function EditorForm({ session, invoice, refreshing, refetchInvoice, onCancel, onCollected, onAlreadyPaid, onSessionClosed }: FormProps) {
  const companyId = useAppSelector(selectActiveCompanyId) as number
  const { refetch: refetchSession } = useGetCurrentSessionQuery({ companyId })
  const [createCollection] = useCreateCollectionMutation()
  const nextKey = useRef(1)
  const [lines, setLines] = useState<Line[]>([emptyLine(0)])
  const [notes, setNotes] = useState('')
  const [touched, setTouched] = useState(false)
  const [notice, setNotice] = useState<{ text: string; retry?: CreateCollectionRequest } | null>(null)
  const idempotency = useIdempotencyKey()
  const { valid, errors, totals } = validateCollection(invoice.balance, lines, notes)

  const update = (key: number, change: Partial<TenderDraft>) => setLines((all) => all.map((l) => (l.key === key ? { ...l, ...change } : l)))

  async function send(body: CreateCollectionRequest) {
    try {
      const result = await createCollection({ companyId, sessionId: session.id, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onCollected(result.data)
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) setNotice({ text: UNCERTAIN, retry: body })
      else if (isApiError(failure) && failure.status === 409) {
        // Otro intento: la clave anterior quedó asociada al rechazo. El editor sigue con las versiones y el saldo nuevos.
        idempotency.renew()
        setNotice({ text: INVOICE_CHANGED })
        const [{ data: freshSession, error: sessionError }, { data: freshInvoice }] = await Promise.all([refetchSession(), refetchInvoice()])
        if (!sessionError && (!freshSession || freshSession.id !== session.id || freshSession.status !== 'OPEN')) onSessionClosed()
        else if (freshInvoice && (freshInvoice.paymentStatus === 'PAID' || toCents(freshInvoice.balance) === 0n)) onAlreadyPaid()
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        setNotice({ text: getErrorMessage(failure) })
      }
    } catch {
      setNotice({ text: getErrorMessage(null) })
    }
  }
  const [submit, saving] = useSingleSubmit(send)

  const body: CreateCollectionRequest = {
    invoiceId: invoice.invoiceId, invoiceVersion: invoice.invoiceVersion, tenders: toTenders(lines), notes: notes.trim() || null,
    sessionVersion: session.version,
  }

  return (
    <form noValidate onSubmit={(event) => {
      event.preventDefault()
      setTouched(true)
      if (valid) void submit(body)
    }}>
      <p>{invoice.invoiceNumber} · {invoice.customerName} · Saldo: {formatMoney(invoice.balance)}</p>
      {notice && (
        <Alert variant={notice.text === INVOICE_CHANGED || notice.retry ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateCollectionRequest)}>Reintentar</Button>}
        </Alert>
      )}
      <div className={styles.section}>
        <h3>Medios de pago</h3>
        <Button variant="secondary" disabled={lines.length >= MAX_TENDERS}
          onClick={() => setLines((all) => [...all, emptyLine(nextKey.current++)])}>
          {ADD_TENDER}
        </Button>
      </div>
      {lines.map((line, i) => {
        const e = errors.lines[i] ?? {}
        const needsReference = TENDERS_WITH_REFERENCE.includes(line.method)
        return (
          <fieldset key={line.key} className={styles.tender} aria-label={`Medio de pago ${i + 1}`} style={{ minInlineSize: 0 }}>
            <SelectField label="Método" required options={METHOD_OPTIONS} value={line.method}
              onChange={(event) => update(line.key, { method: event.target.value as TenderMethod })} />
            <AccountField method={line.method} value={line.account} error={touched || line.amount !== '' ? e.account : undefined}
              onChange={(account) => update(line.key, { account })} onSuggest={(account) => update(line.key, { account })} />
            <MoneyInput label="Monto recibido (RD$)" showPrefix={false} required allowEmpty value={line.amount}
              error={touched || line.amount !== '' ? e.amount : undefined} onChange={(amount) => update(line.key, { amount })} />
            {line.method !== 'CASH' && (
              <TextField label="Referencia" placeholder="Ej.: 000123456" required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off" value={line.reference}
                error={touched || line.reference !== '' ? e.reference : undefined}
                onChange={(event) => update(line.key, { reference: event.target.value })} />
            )}
            <Button variant="secondary" disabled={lines.length === 1}
              onClick={() => setLines((all) => all.filter((l) => l.key !== line.key))}>Eliminar</Button>
          </fieldset>
        )
      })}
      <div className={styles.notes}>
        <TextAreaField label="Observaciones" placeholder="Detalle adicional del cobro..." maxLength={NOTES_MAX} rows={3} value={notes} error={errors.notes}
          onChange={(event) => setNotes(event.target.value)} />
      </div>
      <dl className={styles.totals} aria-live="polite">
        <div><dt>Recibido</dt><dd>{formatMoney(totals.received)}</dd></div>
        <div><dt>Aplicado</dt><dd>{formatMoney(totals.applied)}</dd></div>
        <div><dt>Cambio</dt><dd>{formatMoney(totals.change)}</dd></div>
        <div><dt>Nuevo saldo</dt><dd>{formatMoney(totals.newBalance)}</dd></div>
      </dl>
      <p className={styles.error} role="status">{errors.tenders ? `${errors.tenders}.` : ''}</p>
      <div className={styles.actions}>
        <Button variant="secondary" onClick={onCancel} disabled={saving}>Cancelar</Button>
        <Button type="submit" loading={saving} loadingText="Registrando…" disabled={!valid || refreshing || session.status !== 'OPEN'}>
          {CONFIRM_COLLECTION}
        </Button>
      </div>
    </form>
  )
}
