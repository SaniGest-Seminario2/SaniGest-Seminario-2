import type { Role } from '@/shared/types/session'
import { Button, CountdownButton } from '@/shared/ui'
import { resendAvailableAt, type InvitationActions } from '../model/invitationPolicy'
import type { InvitationDetailBody } from '../model/types'

export type InvitationActor = { role: Role; permissions: readonly string[] }

type Props = {
  invitation: InvitationDetailBody
  actions: InvitationActions
  onResend: (invitation: InvitationDetailBody) => void
  onRevoke: (invitation: InvitationDetailBody) => void
}

/** "Reenviar" (con cuenta atrás o límite) y "Revocar invitación", según la política. */
export function InvitationActionButtons({ invitation, actions, onResend, onRevoke }: Props) {
  return (
    <>
      {actions.canResend && <Button variant="secondary" onClick={() => onResend(invitation)}>Reenviar</Button>}
      {actions.resendBlockedReason === 'cooldown' && (
        <CountdownButton availableAt={resendAvailableAt(invitation)} waitingLabel="Reenviar en" onClick={() => onResend(invitation)}>
          Reenviar
        </CountdownButton>
      )}
      {actions.resendBlockedReason === 'max' && (
        <Button variant="secondary" disabled title="Ya se reenvió 5 veces. Revócala y crea una invitación nueva.">
          Límite de reenvíos alcanzado
        </Button>
      )}
      {actions.canRevoke && <Button variant="secondary" onClick={() => onRevoke(invitation)}>Revocar invitación</Button>}
    </>
  )
}
