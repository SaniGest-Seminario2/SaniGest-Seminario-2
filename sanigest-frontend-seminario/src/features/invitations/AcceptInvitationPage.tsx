import { useEffect, useId, useState, type FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { useAppDispatch } from '@/app/hooks'
import { selectCompany } from '@/features/company/lastCompany'
import { useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { ROLE_LABELS, type AcceptedInvitationBody } from '@/shared/types/session'
import { Actions, Alert, Button, LinkButton, OnboardingLayout, onboardingStyles as s, Panel } from '@/shared/ui'
import { useAcceptInvitationMutation, useDeclineInvitationMutation } from './invitationsApi'
import styles from './invitations.module.css'
import { ACCEPT_PATH, asPendingInvitation, takePendingInvitation, type PendingInvitation } from './pendingInvitation'

const INVALID_LINK = 'El enlace no es válido o ya se usó.'
const FORBIDDEN = 'No pudimos aceptar la invitación. Puede haber vencido, haber sido revocada o pertenecer a otro correo. Pide una nueva al administrador.'
const CONFLICT = 'Ya eres miembro de esta empresa o la invitación ya fue aceptada.'
const BAD_LINK = 'El enlace de invitación está incompleto o dañado.'
const UNCERTAIN = 'No pudimos confirmar la respuesta. Puedes reintentar sin riesgo.'
const CONSENT_REQUIRED = 'Debes marcar la casilla para aceptar la invitación.'

type Outcome =
  | { kind: 'accepted'; result: AcceptedInvitationBody }
  | { kind: 'declined' }
  | { kind: 'error'; message: string; retry: boolean; toCompanies: boolean }

export function AcceptInvitationPage() {
  const location = useLocation()
  // Primero el state de navegación (enlace pegado en /invitations); si no, la capturada antes del login, que se borra
  // del storage al tomarla. El token solo vive en el estado de esta página.
  const [fromState] = useState(() => asPendingInvitation((location.state as { invitation?: unknown } | null)?.invitation))
  const [invitation] = useState<PendingInvitation | null>(() => fromState ?? takePendingInvitation())
  const [outcome, setOutcome] = useState<Outcome | null>(null)
  const [consent, setConsent] = useState(false)
  const [consentError, setConsentError] = useState(false)
  const consentId = useId()
  const { data: myInvitations } = useGetMyInvitationsQuery(undefined, { skip: invitation === null })
  const [accept, acceptState] = useAcceptInvitationMutation()
  const [decline, declineState] = useDeclineInvitationMutation()
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const busy = acceptState.isLoading || declineState.isLoading

  // El state de navegación se guarda en el historial del navegador: se quita para que el token no siga ahí.
  useEffect(() => {
    if (fromState !== null) navigate(ACCEPT_PATH, { replace: true, state: null })
  }, [fromState, navigate])

  if (invitation === null) {
    return (
      <OnboardingLayout title="Únete a tu equipo">
        <Alert variant="error">{INVALID_LINK}</Alert>
        <LinkButton to="/invitations" className={s.link}>Ver mis invitaciones</LinkButton>
      </OnboardingLayout>
    )
  }
  const pending = invitation
  // Datos de la empresa cruzando con mis invitaciones; si no aparece (p. ej. ya vencida), la tarjeta va sin ellos.
  const details = myInvitations?.find((i) => i.invitationId === pending.invitationId)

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
      <OnboardingLayout title="¡Te uniste al equipo!">
        <Alert variant="success">Aceptaste la invitación. Tu rol es {ROLE_LABELS[result.role]}.</Alert>
        <Button block onClick={() => { selectCompany(dispatch, result.companyId); navigate('/', { replace: true }) }}>
          Ir a la empresa
        </Button>
      </OnboardingLayout>
    )
  }

  if (outcome?.kind === 'declined') {
    return (
      <OnboardingLayout title="Invitación rechazada">
        <Alert variant="info">Rechazaste la invitación. Si fue un error, pide una nueva al administrador.</Alert>
        <LinkButton to="/" className={s.link}>Continuar</LinkButton>
      </OnboardingLayout>
    )
  }

  return (
    <OnboardingLayout title="Únete a tu equipo" subtitle="Te invitaron a formar parte de una empresa en SaniGest.">
      {outcome?.kind === 'error' && (
        <Alert variant="error">
          <p>{outcome.message}</p>
          {outcome.toCompanies && <p><Link to="/">Ir a mis empresas</Link></p>}
        </Alert>
      )}
      {outcome?.kind === 'error' && !outcome.retry ? (
        <LinkButton to="/invitations" className={s.link}>Ver mis invitaciones</LinkButton>
      ) : (
      <Panel as="article" aria-label="Invitación">
        {details ? (
          <>
            <h2>{details.companyName}</h2>
            <p>Rol: {ROLE_LABELS[details.role]}</p>
          </>
        ) : (
          <p>Al aceptar, tendrás acceso a la empresa con el rol que te asignaron.</p>
        )}
        <form onSubmit={(event) => void onAccept(event)} noValidate className={s.form}>
          <div>
            <label className={s.check}>
              <input type="checkbox" checked={consent} required aria-required="true" aria-invalid={consentError}
                aria-describedby={consentError ? consentId : undefined}
                onChange={(event) => { setConsent(event.target.checked); setConsentError(false) }} />
              Acepto incorporarme a esta empresa
            </label>
            {consentError && <p id={consentId} className={styles.error}>{CONSENT_REQUIRED}</p>}
          </div>
          <Actions>
            <LinkButton to="/invitations" className={s.link}>Cancelar</LinkButton>
            <Button type="submit" loading={acceptState.isLoading} loadingText="Aceptando…" disabled={busy}>
              {outcome?.kind === 'error' && outcome.retry ? 'Reintentar' : 'Aceptar invitación'}
            </Button>
          </Actions>
        </form>
        <p className={styles.declineLine}>
          ¿No quieres unirte?{' '}
          <Button variant="link" onClick={() => void onDecline()} loading={declineState.isLoading} disabled={busy}>
            Rechazar invitación
          </Button>
        </p>
      </Panel>
      )}
    </OnboardingLayout>
  )
}

function acceptError(error: unknown): Outcome {
  // Aceptar es idempotente para el mismo usuario: tras un 504 se puede repetir sin riesgo.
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
