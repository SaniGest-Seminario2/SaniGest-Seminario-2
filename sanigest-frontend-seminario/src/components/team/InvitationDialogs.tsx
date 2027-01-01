import { useEffect, useState, type ReactNode } from 'react'
import { useAppDispatch } from '@/hooks/common/useAppDispatch'
import { useGetMeQuery } from '@/apis/session/sessionApi'
import { baseApi } from '@/apis/client'
import { getErrorMessage, isApiError, isUncertainWrite } from '@/errors/apiError'
import { RoleBadge } from '@/components/common/memberBadges'
import { useNow } from '@/hooks/common/useNow'
import { translator } from '@/shared/i18n'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, ConfirmDialog, DetailList, Modal, Spinner } from '@/components/ui'
import type { DetailItem } from '@/shared/lib/uiTypes'
import {
  useGetInvitationQuery, useResendInvitationMutation, useRevokeInvitationMutation,
} from '@/apis/team/invitationsApi'
import { getInvitationActions, MAX_RESENDS } from '@/services/team/invitationPolicy'
import { memberDisplayName } from '@/services/team/memberDisplayName'
import type { InvitationDetailBody } from '@/types/team'
import { InvitationActionButtons, type InvitationActor } from './InvitationActionButtons'
import { InvitationStatusBadge } from './InvitationStatusBadge'

const t = translator('team')
const common = translator('common')

export type DialogNotice = { variant: 'success' | 'error'; text: string }

const GONE = t('invitationGone')

function useRefreshInvitations() {
  const dispatch = useAppDispatch()
  return () => dispatch(baseApi.util.invalidateTags(['Invitation']))
}

type DetailProps = {
  companyId: number
  invitation: InvitationDetailBody
  actor: InvitationActor | null
  onResend: (invitation: InvitationDetailBody) => void
  onRevoke: (invitation: InvitationDetailBody) => void
  onClose: () => void
  /** 404: the invitation disappeared; it is closed and the tab gives notice. */
  onGone: () => void
}

/** Detail with the most recent data (`getInvitation`); only the fields with a value are listed. */
export function InvitationDetailModal({ companyId, invitation, actor, onResend, onRevoke, onClose, onGone }: DetailProps) {
  const { data, error, isFetching, refetch } = useGetInvitationQuery({ companyId, invitationId: invitation.id })
  const { data: me } = useGetMeQuery()
  const refresh = useRefreshInvitations()
  const now = useNow(1000)
  const current = data ?? invitation
  const gone = isApiError(error) && error.status === 404
  const memberName = (userId: string) => memberDisplayName({ userId }, me?.id).name

  // 404: it is closed, the list is refreshed (it removes the invitation that disappeared) and the tab gives notice.
  useEffect(() => {
    if (gone) {
      refresh()
      onGone()
    }
  }, [gone]) // eslint-disable-line react-hooks/exhaustive-deps -- only when it becomes 404

  const describeOutcome = (at: string | null, by: string | null): ReactNode =>
    at ? `${formatDateTime(at)}${by ? ` · ${memberName(by)}` : ''}` : null
  const items: DetailItem[] = [
    { label: t('invitedBy'), value: current.invitedBy ? memberName(current.invitedBy) : null },
    { label: t('created'), value: current.createdAt ? formatDateTime(current.createdAt) : null },
    { label: t('expires'), value: current.expiresAt ? formatDateTime(current.expiresAt) : null },
    { label: t('resends'), value: t('resendsOf', { n: current.resendCount, max: MAX_RESENDS }) },
    { label: t('lastSent'), value: current.lastSentAt ? formatDateTime(current.lastSentAt) : null },
    { label: t('accepted'), value: describeOutcome(current.acceptedAt, current.acceptedBy) },
    { label: t('revoked'), value: describeOutcome(current.revokedAt, current.revokedBy) },
    { label: t('declined'), value: describeOutcome(current.declinedAt, current.declinedBy) },
  ].filter((item) => item.value !== null)

  const actions = actor ? getInvitationActions(actor, current, now) : null
  return (
    <Modal open title={current.email} onClose={onClose}
      footer={(
        <Actions>
          {actions && <InvitationActionButtons invitation={current} actions={actions} onResend={onResend} onRevoke={onRevoke} />}
          <Button variant="secondary" onClick={onClose}>{common('close')}</Button>
        </Actions>
      )}>
      <p style={{ margin: '0 0 16px', display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
        <InvitationStatusBadge status={current.status} /> <RoleBadge role={current.role} />
      </p>
      {error && !gone ? (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>{common('retry')}</Button>
        </Alert>
      ) : isFetching && !data ? <Spinner /> : <DetailList items={items} />}
    </Modal>
  )
}

type ActionDialogProps = {
  companyId: number
  invitation: InvitationDetailBody
  onClose: () => void
  /** Closes the dialog and shows the notice in the tab. */
  onDone: (notice: DialogNotice) => void
}

/** Revoking is idempotent: after a 504 "Reintentar" is offered (without doing it on its own). */
export function RevokeInvitationDialog({ companyId, invitation, onClose, onDone }: ActionDialogProps) {
  const [revoke, { isLoading }] = useRevokeInvitationMutation()
  const refresh = useRefreshInvitations()
  const [error, setError] = useState<string | null>(null)
  const [uncertain, setUncertain] = useState(false)

  async function confirm() {
    setError(null)
    try {
      await revoke({ companyId, invitationId: invitation.id }).unwrap()
      onDone({ variant: 'success', text: t('invitationRevoked') })
    } catch (caught) {
      if (isUncertainWrite(caught)) {
        setUncertain(true)
        setError(t('responseUncertain'))
      } else if (isApiError(caught) && caught.status === 400) {
        refresh()
        onDone({ variant: 'error', text: t('revokeTooLate') })
      } else if (isApiError(caught) && caught.status === 404) {
        refresh()
        onDone({ variant: 'error', text: GONE })
      } else if (isApiError(caught) && caught.status === 403) {
        setError(t('revokeForbidden'))
      } else {
        setError(getErrorMessage(caught))
      }
    }
  }

  return (
    <ConfirmDialog open danger title={t('revokeInvitation')} loading={isLoading} error={error}
      description={<p>{t('revokeText', { email: invitation.email })}</p>}
      confirmLabel={uncertain ? common('retry') : t('revokeInvitation')} onConfirm={() => void confirm()} onCancel={onClose} />
  )
}

/** The one for the wait between resends is also a 429, with another code. */
function isMaxResendsError(error: unknown): boolean {
  return isApiError(error) && error.status === 429 && (error.codes?.includes('resendLimit') ?? false)
}

/**
 * Resending is never retried on its own: each send rotates the token and uses up one of the 5 resends. If they ran
 * out, revoking and creating a new invitation with the same email and role is offered.
 */
export function ResendInvitationDialog({ companyId, invitation, onClose, onDone, onReplace }: ActionDialogProps & {
  /** After revoking because the resends ran out: it opens "Invitar usuario" prefilled. */
  onReplace: (invitation: InvitationDetailBody) => void
}) {
  const [resend, resendState] = useResendInvitationMutation()
  const [revoke, revokeState] = useRevokeInvitationMutation()
  const refresh = useRefreshInvitations()
  const [error, setError] = useState<string | null>(null)
  const [maxReached, setMaxReached] = useState(false)

  async function confirmResend() {
    setError(null)
    try {
      await resend({ companyId, invitationId: invitation.id }).unwrap()
      onDone({ variant: 'success', text: t('resent', { email: invitation.email }) })
    } catch (caught) {
      if (isUncertainWrite(caught)) {
        refresh()
        onDone({ variant: 'error', text: t('resendUncertain') })
      } else if (isMaxResendsError(caught)) {
        setMaxReached(true)
        setError(getErrorMessage(caught))
      } else if (isApiError(caught) && caught.status === 429) {
        // Wait: the invitation is refreshed to recalculate when it becomes available again.
        refresh()
        onDone({ variant: 'error', text: getErrorMessage(caught) })
      } else if (isApiError(caught) && caught.status === 400) {
        refresh()
        onDone({ variant: 'error', text: t('notPending') })
      } else if (isApiError(caught) && caught.status === 403) {
        setError(t('resendForbidden'))
      } else {
        setError(getErrorMessage(caught))
      }
    }
  }

  async function revokeAndReplace() {
    setError(null)
    try {
      await revoke({ companyId, invitationId: invitation.id }).unwrap()
      onReplace(invitation)
    } catch (caught) {
      setError(isUncertainWrite(caught) ? t('responseUncertain') : getErrorMessage(caught, { 403: t('revokeForbidden'), 404: GONE }))
    }
  }

  return (
    <ConfirmDialog open title={t('resendInvitation')} loading={resendState.isLoading || revokeState.isLoading} error={error}
      danger={maxReached}
      description={(
        <>
          <p>{t('resendText', { email: invitation.email })}</p>
          <p>{t('resendsSoFar', { n: invitation.resendCount, max: MAX_RESENDS })}</p>
        </>
      )}
      confirmLabel={maxReached ? t('revokeAndCreate') : t('resend')}
      onConfirm={() => void (maxReached ? revokeAndReplace() : confirmResend())} onCancel={onClose} />
  )
}
