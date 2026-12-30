import { translator } from '@/shared/i18n'
import type { Role } from '@/shared/types/session'
import { Button, CountdownButton } from '@/shared/ui'
import { resendAvailableAt, type InvitationActions } from '../model/invitationPolicy'
import type { InvitationDetailBody } from '../model/types'

const t = translator('team')

export type InvitationActor = { role: Role; permissions: readonly string[] }

type Props = {
  invitation: InvitationDetailBody
  actions: InvitationActions
  onResend: (invitation: InvitationDetailBody) => void
  onRevoke: (invitation: InvitationDetailBody) => void
}

/** "Reenviar" (with a countdown or limit) and "Revocar invitación", according to the policy. */
export function InvitationActionButtons({ invitation, actions, onResend, onRevoke }: Props) {
  return (
    <>
      {actions.canResend && <Button variant="secondary" onClick={() => onResend(invitation)}>{t('resend')}</Button>}
      {actions.resendBlockedReason === 'cooldown' && (
        <CountdownButton availableAt={resendAvailableAt(invitation)} waitingLabel={t('resendIn')} onClick={() => onResend(invitation)}>
          {t('resend')}
        </CountdownButton>
      )}
      {actions.resendBlockedReason === 'max' && (
        <Button variant="secondary" disabled title={t('resendLimitHint')}>
          {t('resendLimit')}
        </Button>
      )}
      {actions.canRevoke && <Button variant="secondary" onClick={() => onRevoke(invitation)}>{t('revokeInvitation')}</Button>}
    </>
  )
}
