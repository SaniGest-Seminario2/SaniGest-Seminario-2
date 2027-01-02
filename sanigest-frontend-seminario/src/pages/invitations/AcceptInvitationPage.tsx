import { useEffect, useId, useState, type FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { selectCompany } from '@/services/company/lastCompany'
import { useGetMyInvitationsQuery } from '@/apis/session/sessionApi'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { ROLE_LABELS, type AcceptedInvitationBody } from '@/types/membership'
import { Actions, Alert, Button, LinkButton, OnboardingLayout, onboardingStyles as s, Panel } from '@/components/ui'
import { useAcceptInvitationMutation, useDeclineInvitationMutation } from '@/apis/invitations/invitationsApi'
import styles from '@/components/invitations/invitations.module.css'
import { ACCEPT_PATH, asPendingInvitation, takePendingInvitation, type PendingInvitation } from '@/services/invitations/pendingInvitation'

const t = translator('onboarding')
const common = translator('common')

const INVALID_LINK = t('linkInvalid')
const FORBIDDEN = t('acceptForbidden')
const CONFLICT = t('acceptConflict')
const BAD_LINK = t('linkDamaged')
const UNCERTAIN = t('acceptUncertain')
const CONSENT_REQUIRED = t('consentRequired')

type AcceptanceOutcome =
  | { kind: 'accepted'; result: AcceptedInvitationBody }
  | { kind: 'declined' }
  | { kind: 'error'; message: string; retry: boolean; toCompanies: boolean }

export function AcceptInvitationPage() {
  const location = useLocation()
  // First the navigation state (link pasted in /invitations); otherwise, the one captured before the login, which is
  // deleted from storage when it is taken. The token only lives in this page's state.
  const [fromState] = useState(() => asPendingInvitation((location.state as { invitation?: unknown } | null)?.invitation))
  const [invitation] = useState<PendingInvitation | null>(() => fromState ?? takePendingInvitation())
  const [outcome, setOutcome] = useState<AcceptanceOutcome | null>(null)
  const [consent, setConsent] = useState(false)
  const [consentError, setConsentError] = useState(false)
  const consentId = useId()
  const { data: myInvitations } = useGetMyInvitationsQuery(undefined, { skip: invitation === null })
  const [accept, acceptState] = useAcceptInvitationMutation()
  const [decline, declineState] = useDeclineInvitationMutation()
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const busy = acceptState.isLoading || declineState.isLoading

  // The navigation state is kept in the browser's history: it is removed so that the token does not stay there.
  useEffect(() => {
    if (fromState !== null) navigate(ACCEPT_PATH, { replace: true, state: null })
  }, [fromState, navigate])

  if (invitation === null) {
    return (
      <OnboardingLayout title={t('joinTitle')}>
        <Alert variant="error">{INVALID_LINK}</Alert>
        <LinkButton to="/invitations" className={s.link}>{t('seeInvitations')}</LinkButton>
      </OnboardingLayout>
    )
  }
  const pending = invitation
  // The company's data by matching it with my invitations; if it does not appear (e.g. already expired), the card goes without
  // it.
  const details = myInvitations?.find((myInvitation) => myInvitation.invitationId === pending.invitationId)

  async function onAccept(event?: FormEvent) {
    event?.preventDefault()
    if (!consent) {
      setConsentError(true)
      return
    }
    setOutcome(null)
    try {
      const result = await accept({ invitationId: pending.invitationId, token: pending.token }).unwrap()
      setOutcome({ kind: 'accepted', result })
    } catch (error) {
      setOutcome(acceptError(error))
    }
  }

  async function onDecline() {
    setOutcome(null)
    try {
      await decline(pending.invitationId).unwrap()
      setOutcome({ kind: 'declined' })
    } catch (error) {
      setOutcome({ kind: 'error', message: getErrorMessage(error, { 403: FORBIDDEN }), retry: false, toCompanies: false })
    }
  }

  if (outcome?.kind === 'accepted') {
    const { result } = outcome
    return (
      <OnboardingLayout title={t('joined')}>
        <Alert variant="success">{t('acceptedRole', { role: ROLE_LABELS[result.role] })}</Alert>
        <Button block onClick={() => { selectCompany(dispatch, result.companyId); navigate('/', { replace: true }) }}>
          {t('goToCompany')}
        </Button>
      </OnboardingLayout>
    )
  }

  if (outcome?.kind === 'declined') {
    return (
      <OnboardingLayout title={t('declinedTitle')}>
        <Alert variant="info">{t('declinedText')}</Alert>
        <LinkButton to="/" className={s.link}>{t('continue')}</LinkButton>
      </OnboardingLayout>
    )
  }

  return (
    <OnboardingLayout title={t('joinTitle')} subtitle={t('joinSubtitle')}>
      {outcome?.kind === 'error' && (
        <Alert variant="error">
          <p>{outcome.message}</p>
          {outcome.toCompanies && <p><Link to="/">{t('goToCompanies')}</Link></p>}
        </Alert>
      )}
      {outcome?.kind === 'error' && !outcome.retry ? (
        <LinkButton to="/invitations" className={s.link}>{t('seeInvitations')}</LinkButton>
      ) : (
      <Panel as="article" aria-label={t('invitation')}>
        {details ? (
          <>
            <h2>{details.companyName}</h2>
            <p>{t('roleIs', { role: ROLE_LABELS[details.role] })}</p>
          </>
        ) : (
          <p>{t('acceptNote')}</p>
        )}
        <form onSubmit={(event) => void onAccept(event)} noValidate className={s.form}>
          <div>
            <label className={s.check}>
              <input type="checkbox" checked={consent} required aria-required="true" aria-invalid={consentError}
                aria-describedby={consentError ? consentId : undefined}
                onChange={(event) => { setConsent(event.target.checked); setConsentError(false) }} />
              {t('consent')}
            </label>
            {consentError && <p id={consentId} className={styles.error}>{CONSENT_REQUIRED}</p>}
          </div>
          <Actions>
            <LinkButton to="/invitations" className={s.link}>{common('cancel')}</LinkButton>
            <Button type="submit" loading={acceptState.isLoading} loadingText={t('accepting')} disabled={busy}>
              {outcome?.kind === 'error' && outcome.retry ? common('retry') : t('acceptInvitation')}
            </Button>
          </Actions>
        </form>
        <p className={styles.declineLine}>
          {t('dontWant')}{' '}
          <Button variant="link" onClick={() => void onDecline()} loading={declineState.isLoading} disabled={busy}>
            {t('declineInvitation')}
          </Button>
        </p>
      </Panel>
      )}
    </OnboardingLayout>
  )
}

function acceptError(error: unknown): AcceptanceOutcome {
  // Accepting is idempotent for the same user: after a 504 it can be repeated without risk.
  if (isUncertainWrite(error)) return { kind: 'error', message: UNCERTAIN, retry: true, toCompanies: false }
  if (isApiError(error)) {
    switch (error.status) {
      case 400: return { kind: 'error', message: BAD_LINK, retry: false, toCompanies: false }
      case 403: return { kind: 'error', message: FORBIDDEN, retry: false, toCompanies: false }
      case 409: return { kind: 'error', message: CONFLICT, retry: false, toCompanies: true }
    }
  }
  return { kind: 'error', message: getErrorMessage(error), retry: true, toCompanies: false }
}
