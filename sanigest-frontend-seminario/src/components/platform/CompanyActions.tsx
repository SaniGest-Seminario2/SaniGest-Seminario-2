import { useState, type ReactNode } from 'react'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { formatDate } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, Modal, TextAreaField, TextField } from '@/components/ui'
import styles from './platform.module.css'
import { useExtendTrialMutation, useSetComplimentaryPlanMutation, useSetSuspensionMutation } from '@/apis/platform/platformApi'
import { REASON_MAX, REASON_MIN, TRIAL_MAX_DAYS, type PlatformCompany, type PlatformCompanyDetail } from '@/types/platform'

const t = translator('platform')
const common = translator('common')
const doc = translator('documents')

type Props = { company: PlatformCompany; onChange: (detail: PlatformCompanyDetail) => void }

/** What SaniGest can change in a company. Each change asks for a reason and stays in the log. */
export function CompanyActions(props: Props) {
  const { company } = props
  const suspended = company.status === 'SUSPENDED'
  return (
    <>
      <h3 className={styles.heading}>{common('actions')}</h3>
      <ul className={styles.companyActions}>
        {!suspended && !company.paid && !company.complimentary && <ExtendTrial {...props} />}
        {!suspended && <ComplimentaryPlan {...props} />}
        <SuspensionAction {...props} suspend={!suspended} />
      </ul>
    </>
  )
}

function ExtendTrial({ company, onChange }: Props) {
  const [extend, { error, isLoading, reset }] = useExtendTrialMutation()
  const today = todayIso()
  const currentEnd = todayIso(new Date(company.periodEnd))
  const min = currentEnd > today ? currentEnd : today
  const max = addDays(today, TRIAL_MAX_DAYS)
  const suggested = addDays(min, 15)
  const [endsOn, setEndsOn] = useState(suggested < max ? suggested : max)
  const valid = endsOn >= min && endsOn <= max
  if (min >= max) return null
  return (
    <CompanyActionForm title={t('extendTrial')} text={t('extendText')} confirmLabel={t('extend')}
      error={error && getErrorMessage(error, { 409: t('extendConflict') })}
      loading={isLoading} valid={valid} placeholder={t('extendExample')} onOpen={reset}
      onConfirm={async (reason) => (await extend({ companyId: company.companyId, endsOn, reason })).data} onChange={onChange}>
      <p>{t(currentEnd < today ? 'trialEnded' : 'trialEnds', { company: company.name, date: formatDate(company.periodEnd) })}</p>
      <TextField label={t('newEnd')} type="date" required min={min} max={max} value={endsOn} disabled={isLoading}
        hint={t('newEndHint', { max: TRIAL_MAX_DAYS })}
        onChange={(event) => setEndsOn(event.target.value)} />
    </CompanyActionForm>
  )
}

/** Billing exception: the company always uses Pro at no cost (e.g. those of SaniGest's own owners). */
function ComplimentaryPlan({ company, onChange }: Props) {
  const [change, { error, isLoading, reset }] = useSetComplimentaryPlanMutation()
  const grant = !company.complimentary
  return (
    <CompanyActionForm title={grant ? t('giveFree') : t('removeFree')} confirmLabel={grant ? t('giveFree') : t('remove')}
      text={grant
        ? t('giveFreeText')
        : t('hasFreeText')}
      danger={!grant} error={error && getErrorMessage(error)} loading={isLoading} placeholder={t('freeExample')} onOpen={reset}
      onConfirm={async (reason) => (await change({ companyId: company.companyId, complimentary: grant, reason })).data} onChange={onChange}>
      <p>
        {t(grant ? 'giveFreeEffect' : 'removeFreeEffect', { company: company.name })}
      </p>
    </CompanyActionForm>
  )
}

function SuspensionAction({ company, suspend, onChange }: Props & { suspend: boolean }) {
  const [change, { error, isLoading, reset }] = useSetSuspensionMutation()
  return (
    <CompanyActionForm title={suspend ? t('suspendCompany') : t('reactivateCompany')} confirmLabel={suspend ? t('suspend') : t('reactivate')}
      text={suspend
        ? t('suspendText')
        : t('suspendedText')}
      danger={suspend} error={error && getErrorMessage(error)} loading={isLoading} onOpen={reset}
      reasonLabel={suspend ? t('reasonSeen') : undefined}
      placeholder={suspend ? t('suspendExample') : t('reactivateExample')}
      onConfirm={async (reason) => (await change({ companyId: company.companyId, suspended: suspend, reason })).data} onChange={onChange}>
      <p>
        {t(suspend ? 'suspendEffect' : 'reactivateEffect', { company: company.name })}
      </p>
    </CompanyActionForm>
  )
}

type ActionProps = {
  title: string
  text: string
  confirmLabel: string
  placeholder: string
  reasonLabel?: string
  loading: boolean
  error?: string
  danger?: boolean
  /** Besides the reason. */
  valid?: boolean
  children: ReactNode
  /** Forgets the previous attempt's error. */
  onOpen: () => void
  onConfirm: (reason: string) => Promise<PlatformCompanyDetail | undefined>
  onChange: (detail: PlatformCompanyDetail) => void
}

/** An action with its button and the dialog that explains what will happen and asks for the reason. */
function CompanyActionForm({ title, text, confirmLabel, placeholder, reasonLabel = doc('reason'), loading, error, danger = false, valid = true, children, onOpen, onConfirm, onChange }: ActionProps) {
  const [open, setOpen] = useState(false)
  const [reason, setReason] = useState('')
  const ready = valid && reason.trim().length >= REASON_MIN
  const close = () => { setOpen(false); setReason('') }
  async function submit() {
    if (!ready || loading) return
    const detail = await onConfirm(reason.trim())
    if (detail) { close(); onChange(detail) }
  }
  return (
    <li>
      <p>{text}</p>
      <Button variant="secondary" onClick={() => { onOpen(); setOpen(true) }}>{title}</Button>
      <Modal open={open} title={title} onClose={close} busy={loading}>
        {open && (
          <form className={styles.dialog} onSubmit={(event) => { event.preventDefault(); void submit() }}>
            {error && <Alert variant="error">{error}</Alert>}
            {children}
            <TextAreaField label={reasonLabel} required rows={2} maxLength={REASON_MAX} value={reason} disabled={loading}
              placeholder={placeholder} onChange={(event) => setReason(event.target.value)} />
            <Actions>
              <Button variant="secondary" onClick={close} disabled={loading}>{common('cancel')}</Button>
              <Button type="submit" variant={danger ? 'danger' : 'primary'} loading={loading} disabled={!ready}>{confirmLabel}</Button>
            </Actions>
          </form>
        )}
      </Modal>
    </li>
  )
}
