import { useRef, useState } from 'react'
import { Link } from 'react-router'
import { useGetMeQuery, useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { formatDateTime } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type MyInvitationBody } from '@/shared/types/session'
import {
  Actions, Alert, Badge, Button, EmptyState, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, Spinner,
} from '@/shared/ui'
import styles from './invitations.module.css'
import { InvitationLinkInput } from './InvitationLinkInput'
import { useDeclineInvitationMutation } from './invitationsApi'

const GONE = 'Esta invitación ya no está disponible.'

export function MyInvitationsPage() {
  const { data, error, isLoading, refetch } = useGetMyInvitationsQuery()
  const { data: me } = useGetMeQuery()
  const [notice, setNotice] = useState<{ variant: 'success' | 'error'; text: string } | null>(null)
  const linkInput = useRef<HTMLInputElement>(null)
  const [prompted, setPrompted] = useState(false)

  // Aceptar exige el token del correo: el botón de cada invitación lleva al campo del enlace.
  function promptForLink() {
    setPrompted(true)
    linkInput.current?.focus()
  }

  let content
  if (isLoading) {
    content = <Spinner label="Cargando invitaciones…" />
  } else if (error) {
    content = (
      <Alert variant="error">
        <p>{getErrorMessage(error)}</p>
        <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
      </Alert>
    )
  } else if (!data || data.length === 0) {
    content = (
      <Panel className={s.panel}>
        <EmptyState title="No tienes invitaciones pendientes"
          description={me
            ? `Pide al administrador de la empresa que te invite a ${me.email}.`
            : 'Pide al administrador de la empresa que te invite a tu correo.'}
          action={<Link to="/companies/new">Registrar empresa</Link>} />
      </Panel>
    )
  } else {
    content = (
      <>
        {data.map((invitation) => (
          <InvitationItem key={invitation.invitationId} invitation={invitation} onResult={setNotice} onAccept={promptForLink} />
        ))}
      </>
    )
  }

  return (
    <OnboardingLayout title="Mis invitaciones" subtitle="Invitaciones pendientes para unirte a una empresa.">
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      <Panel className={s.panel}>
        <InvitationLinkInput inputRef={linkInput} prompted={prompted} />
      </Panel>
      {content}
      <LinkButton to="/" className={s.link}>Volver</LinkButton>
    </OnboardingLayout>
  )
}

type ItemProps = {
  invitation: MyInvitationBody
  onResult: (notice: { variant: 'success' | 'error'; text: string }) => void
  onAccept: () => void
}

function InvitationItem({ invitation, onResult, onAccept }: ItemProps) {
  const [confirming, setConfirming] = useState(false)
  const [decline, { isLoading }] = useDeclineInvitationMutation()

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
          <Button onClick={onAccept}>Aceptar</Button>
        </Actions>
      )}
    </Panel>
  )
}
