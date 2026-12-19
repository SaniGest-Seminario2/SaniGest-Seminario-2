import { useState } from 'react'
import { useNavigate } from 'react-router'
import { getErrorMessage } from '@/shared/api'
import { formatDateTime } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type MyInvitationBody } from '@/shared/types/session'
import { Actions, Badge, Button, onboardingStyles as s, Panel } from '@/shared/ui'
import styles from './invitations.module.css'
import { useDeclineInvitationMutation } from './invitationsApi'
import { ACCEPT_PATH } from './pendingInvitation'

const GONE = 'Esta invitación ya no está disponible.'

export type InvitationNotice = { variant: 'success' | 'error'; text: string }

type InvitationItemProps = {
  invitation: MyInvitationBody
  onResult: (notice: InvitationNotice) => void
}

/** Una invitación pendiente con sus acciones. La usan "Mis invitaciones" y la bienvenida. */
export function InvitationItem({ invitation, onResult }: InvitationItemProps) {
  const navigate = useNavigate()
  const [confirming, setConfirming] = useState(false)
  const [decline, { isLoading }] = useDeclineInvitationMutation()

  // Aceptar pasa por la misma página que el enlace del correo (consentimiento, errores y resultado), pero sin token: el
  // backend autoriza con el correo verificado.
  function accept() {
    navigate(ACCEPT_PATH, { state: { invitation: { invitationId: invitation.invitationId } } })
  }

  async function confirmDecline() {
    try {
      await decline(invitation.invitationId).unwrap()
      onResult({ variant: 'success', text: `Rechazaste la invitación de ${invitation.companyName}.` })
    } catch (error) {
      onResult({ variant: 'error', text: getErrorMessage(error, { 403: GONE }) })
      setConfirming(false)
    }
  }

  return (
    <Panel as="article" className={s.panel} aria-labelledby={`inv-${invitation.invitationId}`}>
      <h2 id={`inv-${invitation.invitationId}`}>{invitation.companyName}</h2>
      <p className={styles.meta}><Badge tone="info">{ROLE_LABELS[invitation.role]}</Badge></p>
      <dl className={styles.dates}>
        <div><dt>Recibida</dt><dd>{formatDateTime(invitation.createdAt)}</dd></div>
        <div><dt>Vence</dt><dd>{formatDateTime(invitation.expiresAt)}</dd></div>
      </dl>
      {confirming ? (
        <div role="group" aria-label="Confirmar rechazo">
          <p>¿Rechazar la invitación de {invitation.companyName}? No podrás aceptarla después.</p>
          <Actions>
            <Button variant="secondary" onClick={() => setConfirming(false)} disabled={isLoading}>Cancelar</Button>
            <Button variant="danger" loading={isLoading} loadingText="Rechazando…" onClick={() => void confirmDecline()}>
              Sí, rechazar
            </Button>
          </Actions>
        </div>
      ) : (
        <Actions>
          <Button variant="secondary" onClick={() => setConfirming(true)}>Rechazar</Button>
          <Button onClick={accept}>Aceptar</Button>
        </Actions>
      )}
    </Panel>
  )
}
