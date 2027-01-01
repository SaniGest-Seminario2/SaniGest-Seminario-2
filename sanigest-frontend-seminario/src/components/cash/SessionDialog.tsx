import { useState } from 'react'
import { useActiveCompanyId } from '@/hooks/company/useActiveCompanyId'
import { getErrorMessage, isApiError, isUncertainWrite, parseFieldErrors } from '@/errors/apiError'
import { useIdempotencyKey } from '@/hooks/common/useIdempotencyKey'
import { useSingleSubmit } from '@/hooks/common/useSingleSubmit'
import { formatMoney } from '@/shared/lib/money'
import { Alert, Button, Modal, MoneyInput, TextAreaField } from '@/components/ui'
import { useCloseSessionMutation, useGetSessionQuery, useOpenSessionMutation } from '@/apis/cash/cashApi'
import { useGetCurrentSessionQuery } from '@/apis/cash-session/currentSessionApi'
import type { CashSession } from '@/types/cashSession'
import { DurationField } from './DurationField'
import {
  cashDifference, closingNotesRequired, COUNTED_REQUIRED, differenceTone, FLOAT_REQUIRED, NOTES_MAX, NOTES_REQUIRED,
} from '@/services/cash/cashMath'
import {
  ALREADY_OPEN, CLOSE_TITLE, closingPrompt, CONFIRM_CLOSE, OPEN_TITLE, OPENING_PROMPT, SESSION_CHANGED, UNCERTAIN,
} from '@/constants/cash'
import { DEFAULT_HOURS, hoursRange, MAX_HOURS, parseHours } from '@/services/cash/sessionTime'
import type { CloseSessionRequest, OpenSessionRequest } from '@/types/cash'
import { useNow } from '@/hooks/cash/useNow'
import styles from './Cash.module.css'
import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('cash')

type Props = {
  /** `null` = closed; `'open'` opens the register; a shift, its count. */
  mode: 'open' | CashSession | null
  onClose: () => void
  onOpened: () => void
  /** On opening, the 409 was an already open shift (another tab, for example): that shift is shown. */
  onAlreadyOpen: () => void
  onClosed: (session: CashSession) => void
}

/** `#panel-turno` of the mockup inside the accessible modal: opening with an initial float, or count with confirmation. */
export function SessionDialog({ mode, onClose, onOpened, onAlreadyOpen, onClosed }: Props) {
  const [busy, setBusy] = useState(false)
  return (
    <Modal open={mode !== null} title={mode === 'open' ? OPEN_TITLE : CLOSE_TITLE} onClose={onClose} busy={busy}>
      {mode === 'open' && <OpenForm onClose={onClose} onOpened={onOpened} onAlreadyOpen={onAlreadyOpen} onBusy={setBusy} />}
      {mode !== null && mode !== 'open' && <CloseForm session={mode} onClose={onClose} onClosed={onClosed} onBusy={setBusy} />}
    </Modal>
  )
}

function OpenForm({ onClose, onOpened, onAlreadyOpen, onBusy }: Pick<Props, 'onClose' | 'onOpened' | 'onAlreadyOpen'> & { onBusy: (right: boolean) => void }) {
  const companyId = useActiveCompanyId() as number
  const [openSession] = useOpenSessionMutation()
  const { refetch } = useGetCurrentSessionQuery({ companyId })
  const idempotency = useIdempotencyKey()
  const [amount, setAmount] = useState('')
  const [duration, setDuration] = useState(String(DEFAULT_HOURS))
  const now = useNow()
  const [errors, setErrors] = useState<{ openingFloat?: string; durationHours?: string }>({})
  const [notice, setNotice] = useState<{ text: string; retry?: OpenSessionRequest } | null>(null)

  async function send(body: OpenSessionRequest) {
    onBusy(true)
    try {
      const result = await openSession({ companyId, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onOpened()
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) setNotice({ text: UNCERTAIN, retry: body })
      else if (isApiError(failure) && failure.status === 409) {
        idempotency.renew()
        const { data: current } = await refetch()
        if (current && current.status === 'OPEN') onAlreadyOpen()
        else setNotice({ text: getErrorMessage(failure) })
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        const fields = isApiError(failure) ? parseFieldErrors(failure.detail) : {}
        if (fields.openingFloat || fields.durationHours) setErrors({ openingFloat: fields.openingFloat, durationHours: fields.durationHours })
        else setNotice({ text: getErrorMessage(failure) })
      }
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)

  return (
    <form noValidate onSubmit={(event) => {
      event.preventDefault()
      const durationHours = parseHours(duration, MAX_HOURS)
      if (amount !== '' && durationHours !== null) void submit({ openingFloat: amount, durationHours })
      else setErrors({ openingFloat: amount === '' ? FLOAT_REQUIRED : undefined, durationHours: durationHours === null ? hoursRange(MAX_HOURS) : undefined })
    }}>
      <p>{OPENING_PROMPT}</p>
      {notice && <SubmissionNotice text={notice.text} onRetry={notice.retry !== undefined ? () => void submit(notice.retry as OpenSessionRequest) : undefined} saving={saving} />}
      <MoneyInput label={t('cashAmount')} showPrefix={false} required allowEmpty value={amount} error={errors.openingFloat}
        onChange={(value) => { setAmount(value); setErrors((entry) => ({ ...entry, openingFloat: undefined })) }} />
      <div className={styles.notes}>
        <DurationField label={t('duration')} value={duration} max={MAX_HOURS} from={now} now={now} error={errors.durationHours}
          onChange={(value) => { setDuration(value); setErrors((entry) => ({ ...entry, durationHours: undefined })) }} />
      </div>
      <div className={styles.actions}>
        <Button variant="secondary" onClick={onClose} disabled={saving}>{common('cancel')}</Button>
        <Button type="submit" loading={saving} loadingText={t('opening')}>{common('confirm')}</Button>
      </div>
    </form>
  )
}

function SubmissionNotice({ text, onRetry, saving }: { text: string; onRetry?: () => void; saving: boolean }) {
  return (
    <Alert variant={onRetry || text === SESSION_CHANGED || text === ALREADY_OPEN ? 'info' : 'error'}>
      <p>{text}</p>
      {onRetry && <Button variant="link" onClick={onRetry} disabled={saving}>{common('retry')}</Button>}
    </Alert>
  )
}

type CloseProps = { session: CashSession; onClose: () => void; onClosed: (cashSession: CashSession) => void; onBusy: (right: boolean) => void }

function CloseForm({ session, onClose, onClosed, onBusy }: CloseProps) {
  const companyId = useActiveCompanyId() as number
  const [closeSession] = useCloseSessionMutation()
  // By its id and not the current shift: it may be another cashier's.
  const { currentData: fresh, refetch } = useGetSessionQuery({ companyId, sessionId: session.id })
  // After a 409 the shift read again is used: its expected amount and its version.
  const current = fresh ?? session
  const idempotency = useIdempotencyKey()
  const [counted, setCounted] = useState('')
  const [notes, setNotes] = useState('')
  const [step, setStep] = useState<'form' | 'confirm'>('form')
  const [errors, setErrors] = useState<{ countedCash?: string; notes?: string }>({})
  const [notice, setNotice] = useState<{ text: string; retry?: CloseSessionRequest } | null>(null)
  const expected = current.totals.expectedCash
  const difference = cashDifference(counted, expected)
  const tone = difference === null ? null : differenceTone(difference)
  const needsNotes = closingNotesRequired(difference)

  async function send(body: CloseSessionRequest) {
    onBusy(true)
    try {
      const result = await closeSession({ companyId, sessionId: current.id, body, idempotencyKey: idempotency.keyFor(body) })
      if (result.data) {
        onClosed(result.data)
        return
      }
      const failure = result.error
      if (isUncertainWrite(failure)) setNotice({ text: UNCERTAIN, retry: body })
      else if (isApiError(failure) && failure.status === 409) {
        idempotency.renew()
        setNotice({ text: SESSION_CHANGED })
        setStep('form')
        void refetch()
      } else {
        if (isApiError(failure) && failure.status === 400) idempotency.rejected()
        const fields = isApiError(failure) ? parseFieldErrors(failure.detail) : {}
        setStep('form')
        if (fields.countedCash || fields.notes) setErrors({ countedCash: fields.countedCash, notes: fields.notes })
        else setNotice({ text: getErrorMessage(failure) })
      }
    } finally {
      onBusy(false)
    }
  }
  const [submit, saving] = useSingleSubmit(send)

  function reviewCount() {
    const next: typeof errors = {}
    if (counted === '') next.countedCash = COUNTED_REQUIRED
    if (needsNotes && notes.trim() === '') next.notes = NOTES_REQUIRED
    setErrors(next)
    if (!next.countedCash && !next.notes) setStep('confirm')
  }

  const body: CloseSessionRequest = { countedCash: counted, notes: notes.trim() || null, version: current.version }
  return (
    <form noValidate onSubmit={(event) => {
      event.preventDefault()
      if (step === 'form') reviewCount()
      else void submit(body)
    }}>
      <p>{closingPrompt(expected)}</p>
      {notice && <SubmissionNotice text={notice.text} onRetry={notice.retry ? () => void submit(notice.retry as CloseSessionRequest) : undefined} saving={saving} />}
      {step === 'form' ? (
        <>
          <MoneyInput label={t('cashAmount')} showPrefix={false} required allowEmpty value={counted} error={errors.countedCash}
            onChange={(value) => { setCounted(value); setErrors((entry) => ({ ...entry, countedCash: undefined })) }} />
          <p className={`${styles.difference} ${tone ? styles[tone] : ''}`} aria-live="polite">
            {t('differenceValue', { amount: difference === null ? '—' : formatMoney(difference) })}
          </p>
          <div className={styles.notes}>
            <TextAreaField label={t('countNotes')} placeholder={t('countNotesPlaceholder')} required={needsNotes} maxLength={NOTES_MAX} rows={3} value={notes} error={errors.notes}
              hint={needsNotes ? t('countNotesHint') : undefined}
              onChange={(event) => { setNotes(event.target.value); setErrors((entry) => ({ ...entry, notes: undefined })) }} />
          </div>
        </>
      ) : (
        <dl className={styles.receipt}>
          <dt>{t('expected')}</dt><dd>{formatMoney(expected)}</dd>
          <dt>{t('counted')}</dt><dd>{formatMoney(counted)}</dd>
          <dt>{t('difference')}</dt><dd className={tone ? styles[tone] : undefined}>{formatMoney(difference ?? '0.00')}</dd>
        </dl>
      )}
      <div className={styles.actions}>
        <Button variant="secondary" disabled={saving} onClick={step === 'confirm' ? () => setStep('form') : onClose}>
          {step === 'confirm' ? common('back') : common('cancel')}
        </Button>
        <Button type="submit" loading={saving} loadingText={t('closing')}>{step === 'confirm' ? CONFIRM_CLOSE : common('confirm')}</Button>
      </div>
    </form>
  )
}
