import { useState } from 'react'
import { Link } from 'react-router'
import { usePlatformAccess } from '@/features/platform/platformAccess'
import { useGetMeQuery, useGetMyInvitationsQuery } from '@/features/session/sessionApi'
import { getErrorMessage } from '@/shared/api'
import { Alert, Button, EmptyState, LinkButton, OnboardingLayout, onboardingStyles as s, Panel, Spinner } from '@/shared/ui'
import { InvitationItem, type InvitationNotice } from './InvitationItem'
import { InvitationLinkInput } from './InvitationLinkInput'

export function MyInvitationsPage() {
  const { data, error, isLoading, refetch } = useGetMyInvitationsQuery()
  const { data: me } = useGetMeQuery()
  const platform = usePlatformAccess() !== 'none'
  const [notice, setNotice] = useState<InvitationNotice | null>(null)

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
          action={platform ? undefined : <Link to="/companies/new">Registrar empresa</Link>} />
      </Panel>
    )
  } else {
    content = (
      <>
        {data.map((invitation) => (
          <InvitationItem key={invitation.invitationId} invitation={invitation} onResult={setNotice} />
        ))}
      </>
    )
  }

  return (
    <OnboardingLayout title="Mis invitaciones" subtitle="Invitaciones pendientes para unirte a una empresa.">
      {notice && <Alert variant={notice.variant}>{notice.text}</Alert>}
      {content}
      <Panel className={s.panel}>
        <InvitationLinkInput />
      </Panel>
      <LinkButton to="/" className={s.link}>Volver</LinkButton>
    </OnboardingLayout>
  )
}
