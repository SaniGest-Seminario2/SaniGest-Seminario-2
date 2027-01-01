import { useEffect, useRef, useState, type RefObject } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { useGetReceivableQuery } from '@/apis/receivables/receivablesApi'
import { AccountField } from '@/components/shared-ledger/AccountField'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { toCents } from '@/shared/lib/decimal'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, Modal, MoneyInput, SelectField, Spinner, TextAreaField, TextField } from '@/components/ui'
import { useCreateCollectionMutation } from '@/apis/cash/cashApi'
import { useGetCurrentSessionQuery } from '@/apis/cash-session/currentSessionApi'
import type { CashSession } from '@/types/cashSession'
import { MAX_TENDERS, NOTES_MAX, REFERENCE_MAX, toTenders, validateCollection, type TenderDraft } from '@/services/cash/cashMath'
import { ADD_TENDER, CONFIRM_COLLECTION, EDITOR_TITLE, INVOICE_CHANGED, UNCERTAIN } from '@/constants/cash'
import {
  TENDER_METHOD_LABELS, TENDER_METHODS, TENDERS_WITH_REFERENCE, type CreateCollectionRequest, type CreateCollectionResponse,
  type TenderMethod,
} from '@/types/cash'
import styles from './Cash.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('cash')

const METHOD_OPTIONS = TENDER_METHODS.map((value) => ({ value, label: TENDER_METHOD_LABELS[value] }))

type TenderLine = TenderDraft & { key: number }
const emptyLine = (key: number): TenderLine => ({ key, method: 'CASH', account: '', amount: '', reference: '' })

type Props = {
  /** `null` = closed. */
  invoiceId: string | null
  /** The open shift; without it nothing can be collected. */
  session: CashSession | null
  onCancel: () => void
  /** After the collection, with the server's response (the receipt). */
  onCollected: (result: CreateCollectionResponse) => void
  /** When it was read again after a 409, the invoice was already paid. */
  onAlreadyPaid: () => void
  /** When it was read again after a 409, the shift was no longer open. */
  onSessionClosed: () => void
  /** When it was read again after a 409, the shift had expired. */
  onSessionExpired: () => void
}

/**
 * `#editor-cobro` of the mockup inside the accessible modal: several payment methods, change only in cash and exact
 * decimal arithmetic. The body is mounted on each opening, with its own `Idempotency-Key`.
 */
export function CollectionEditor({ invoiceId, session, ...rest }: Props) {
  const [busy, setBusy] = useState(false)
  const firstField = useRef<HTMLSelectElement>(null)
  const target = invoiceId !== null && session !== null ? { invoiceId, session } : null
  return (
    <Modal open={target !== null} title={EDITOR_TITLE} onClose={rest.onCancel} busy={busy} initialFocusRef={firstField} wide>
      {target && <EditorBody key={target.invoiceId} {...rest} {...target} onBusy={setBusy} firstField={firstField} />}
    </Modal>
  )
}

type BodyProps = Omit<Props, 'invoiceId' | 'session'> & {
  invoiceId: string
  session: CashSession
  onBusy: (busy: boolean) => void
  /** First payment method: it receives the focus on opening. */
  firstField: RefObject<HTMLSelectElement | null>
}

function EditorBody(props: BodyProps) {
  const companyId = useActiveCompanyId() as number
  const { data, error, refetch, isFetching } = useGetReceivableQuery({ companyId, invoiceId: props.invoiceId }, { refetchOnMountOrArgChange: true })
  if (data) return <EditorForm {...props} invoice={data} refreshing={isFetching} refetchInvoice={refetch} />
  if (error) {
    return <Alert variant="error"><p>{getErrorMessage(error)}</p><Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button></Alert>
  }
  return <Spinner />
}

type CollectableInvoice = NonNullable<ReturnType<typeof useGetReceivableQuery>['data']>
type FormProps = BodyProps & { invoice: CollectableInvoice; refreshing: boolean; refetchInvoice: () => PromiseLike<{ data?: CollectableInvoice }> }

function EditorForm({ session, invoice, refreshing, refetchInvoice, onCancel, onCollected, onAlreadyPaid, onSessionClosed, onSessionExpired, onBusy, firstField }: FormProps) {
  const companyId = useActiveCompanyId() as number
  const { refetch: refetchSession } = useGetCurrentSessionQuery({ companyId })
  const [createCollection] = useCreateCollectionMutation()
  const nextKey = useRef(1)
  const [lines, setLines] = useState<TenderLine[]>([emptyLine(0)])
  const [notes, setNotes] = useState('')
  const [touched, setTouched] = useState(false)
  const [notice, setNotice] = useState<{ text: string; retry?: CreateCollectionRequest } | null>(null)
  const idempotency = useIdempotencyKey()
  // If the invoice took long to read, the modal already opened without this field: it receives the focus when it appears.
  useEffect(() => firstField.current?.focus(), [firstField])
  const { valid, errors, totals } = validateCollection(invoice.balance, lines, notes)

  const update = (key: number, change: Partial<TenderDraft>) => setLines((all) => all.map((line) => (line.key === key ? { ...line, ...change } : line)))

  async function sendCollection(body: CreateCollectionRequest) {
    onBusy(true)
    try {
      const result = await createCollection({ companyId, sessionId: session.id, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onCollected(result.data)
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) setNotice({ text: UNCERTAIN, retry: body })
      else if (isApiError(failure) && failure.status === 409) {
        // Another attempt: the previous key was left associated with the rejection. The editor continues with the new versions
        // and balance.
        idempotency.renew()
        setNotice({ text: INVOICE_CHANGED })
        const [{ data: freshSession, error: sessionError }, { data: freshInvoice }] = await Promise.all([refetchSession(), refetchInvoice()])
        if (!sessionError && (!freshSession || freshSession.id !== session.id || freshSession.status !== 'OPEN')) onSessionClosed()
        else if (freshSession?.expired) onSessionExpired()
        else if (freshInvoice && (freshInvoice.paymentStatus === 'PAID' || toCents(freshInvoice.balance) === 0n)) onAlreadyPaid()
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        setNotice({ text: getErrorMessage(failure) })
      }
    } catch {
      setNotice({ text: getErrorMessage(null) })
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(sendCollection)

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
      <p>{t('invoiceBalance', { invoice: invoice.invoiceNumber, customer: invoice.customerName, balance: formatMoney(invoice.balance) })}</p>
      {notice && (
        <Alert variant={notice.text === INVOICE_CHANGED || notice.retry ? 'info' : 'error'}>
          <p>{notice.text}</p>
          {notice.retry && <Button variant="link" disabled={saving} onClick={() => void submit(notice.retry as CreateCollectionRequest)}>{common('retry')}</Button>}
        </Alert>
      )}
      <div className={styles.section}>
        <h3>{t('tenders')}</h3>
        <Button variant="secondary" disabled={lines.length >= MAX_TENDERS}
          onClick={() => setLines((all) => [...all, emptyLine(nextKey.current++)])}>
          {ADD_TENDER}
        </Button>
      </div>
      {lines.map((line, index) => {
        const tenderErrors = errors.lines[index] ?? {}
        const needsReference = TENDERS_WITH_REFERENCE.includes(line.method)
        return (
          <fieldset key={line.key} className={styles.tender} aria-label={t('tenderNumber', { number: index + 1 })} style={{ minInlineSize: 0 }}>
            <SelectField ref={index === 0 ? firstField : undefined} label={t('method')} required options={METHOD_OPTIONS} value={line.method}
              onChange={(event) => update(line.key, { method: event.target.value as TenderMethod })} />
            <AccountField method={line.method} value={line.account} error={touched || line.amount !== '' ? tenderErrors.account : undefined}
              onChange={(account) => update(line.key, { account })} onSuggest={(account) => update(line.key, { account })} />
            <MoneyInput label={t('amountReceived')} showPrefix={false} required allowEmpty value={line.amount}
              error={touched || line.amount !== '' ? tenderErrors.amount : undefined} onChange={(amount) => update(line.key, { amount })} />
            {line.method !== 'CASH' && (
              <TextField label={t('reference')} placeholder={t('referencePlaceholder')} required={needsReference} maxLength={REFERENCE_MAX} autoComplete="off" value={line.reference}
                error={touched || line.reference !== '' ? tenderErrors.reference : undefined}
                onChange={(event) => update(line.key, { reference: event.target.value })} />
            )}
            <Button variant="secondary" disabled={lines.length === 1}
              onClick={() => setLines((all) => all.filter((existing) => existing.key !== line.key))}>{common('delete')}</Button>
          </fieldset>
        )
      })}
      <div className={styles.notes}>
        <TextAreaField label={t('remarks')} placeholder={t('remarksPlaceholder')} maxLength={NOTES_MAX} rows={2} value={notes} error={errors.notes}
          onChange={(event) => setNotes(event.target.value)} />
      </div>
      <dl className={styles.totals} aria-live="polite">
        <div><dt>{t('received')}</dt><dd>{formatMoney(totals.received)}</dd></div>
        <div><dt>{t('applied')}</dt><dd>{formatMoney(totals.applied)}</dd></div>
        <div><dt>{t('change')}</dt><dd>{formatMoney(totals.change)}</dd></div>
        <div><dt>{t('newBalance')}</dt><dd>{formatMoney(totals.newBalance)}</dd></div>
      </dl>
      <p className={styles.error} role="status">{errors.tenders ? `${errors.tenders}.` : ''}</p>
      <div className={styles.actions}>
        <Button variant="secondary" onClick={onCancel} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={t('collecting')} disabled={!valid || refreshing || session.status !== 'OPEN'}>
          {CONFIRM_COLLECTION}
        </Button>
      </div>
    </form>
  )
}
