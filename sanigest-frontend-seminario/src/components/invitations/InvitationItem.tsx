import { useState } from 'react'
import { useNavigate } from 'react-router'
import { getErrorMessage } from '@/errors/apiError'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { ROLE_LABELS, type MyInvitationBody } from '@/types/membership'
import { Actions, Badge, Button, onboardingStyles as s, Panel } from '@/components/ui'
import styles from './invitations.module.css'
import { useDeclineInvitationMutation } from '@/apis/invitations/invitationsApi'
import { ACCEPT_PATH } from '@/services/invitations/pendingInvitation'

const t = translator('onboarding')
const common = translator('common')

const GONE = t('invitationGone')

export type InvitationNotice = { variant: 'success' | 'error'; text: string }

type InvitationItemProps = {
  invitation: MyInvitationBody
  onResult: (notice: InvitationNotice) => void
}

/** A pending invitation with its actions. "Mis invitaciones" and the welcome page use it. */
export function InvitationItem({ invitation, onResult }: InvitationItemProps) {
  const navigate = useNavigate()
  const [confirming, setConfirming] = useState(false)
  const [decline, { isLoading }] = useDeclineInvitationMutation()

  // Accepting goes through the same page as the email's link (consent, errors and result), but without a token: the
  // backend authorizes with the verified email.
  function acceptInvitation() {
    navigate(ACCEPT_PATH, { state: { invitation: { invitationId: invitation.invitationId } } })
  }

  async function confirmDecline() {
    try {
      await decline(invitation.invitationId).unwrap()
      onResult({ variant: 'success', text: t('declinedFrom', { company: invitation.companyName }) })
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
        <div><dt>{t('received')}</dt><dd>{formatDateTime(invitation.createdAt)}</dd></div>
        <div><dt>{t('expires')}</dt><dd>{formatDateTime(invitation.expiresAt)}</dd></div>
      </dl>
      {confirming ? (
        <div role="group" aria-label={t('confirmDecline')}>
          <p>{t('confirmDeclineText', { company: invitation.companyName })}</p>
          <Actions>
            <Button variant="secondary" onClick={() => setConfirming(false)} disabled={isLoading}>{common('cancel')}</Button>
            <Button variant="danger" loading={isLoading} loadingText={t('declining')} onClick={() => void confirmDecline()}>
              {t('yesDecline')}
            </Button>
          </Actions>
        </div>
      ) : (
        <Actions>
          <Button variant="secondary" onClick={() => setConfirming(true)}>{t('decline')}</Button>
          <Button onClick={acceptInvitation}>{t('accept')}</Button>
        </Actions>
      )}
    </Panel>
  )
}
