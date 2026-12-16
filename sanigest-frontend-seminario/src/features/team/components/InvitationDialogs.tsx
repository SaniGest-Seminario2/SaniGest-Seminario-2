import { useEffect, useState, type ReactNode } from 'react'
import { useAppDispatch } from '@/app/hooks'
import { useGetMeQuery } from '@/features/session/sessionApi'
import { baseApi, getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { RoleBadge } from '@/shared/components/badges'
import { useNow } from '@/shared/hooks/useNow'
import { formatDateTime } from '@/shared/lib/formatDate'
import { Actions, Alert, Button, ConfirmDialog, DetailList, Modal, Spinner, type DetailItem } from '@/shared/ui'
import {
  useGetInvitationQuery, useResendInvitationMutation, useRevokeInvitationMutation,
} from '../api/invitationsApi'
import { getInvitationActions, MAX_RESENDS } from '../model/invitationPolicy'
import { memberDisplayName } from '../model/memberDisplayName'
import type { InvitationDetailBody } from '../model/types'
import { InvitationActionButtons, type InvitationActor } from './InvitationActionButtons'
import { InvitationStatusBadge } from './InvitationStatusBadge'

export type Notice = { variant: 'success' | 'error'; text: string }

const GONE = 'La invitación ya no existe.'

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
  /** 404: la invitación desapareció; se cierra y se avisa en la pestaña. */
  onGone: () => void
}

/** Detalle con los datos más recientes (`getInvitation`); solo se listan los campos con valor. */
export function InvitationDetailModal({ companyId, invitation, actor, onResend, onRevoke, onClose, onGone }: DetailProps) {
  const { data, error, isFetching, refetch } = useGetInvitationQuery({ companyId, invitationId: invitation.id })
  const { data: me } = useGetMeQuery()
  const refresh = useRefreshInvitations()
  const now = useNow(1000)
  const current = data ?? invitation
  const gone = isApiError(error) && error.status === 404
  const who = (userId: string) => memberDisplayName({ userId }, me?.id).name

  // 404: se cierra, se refresca la lista (quita la invitación desaparecida) y la pestaña avisa.
  useEffect(() => {
    if (gone) {
      refresh()
      onGone()
    }
  }, [gone]) // eslint-disable-line react-hooks/exhaustive-deps -- solo al pasar a 404

  const outcome = (at: string | null, by: string | null): ReactNode =>
    at ? `${formatDateTime(at)}${by ? ` · ${who(by)}` : ''}` : null
  const items: DetailItem[] = [
    { label: 'Invitada por', value: current.invitedBy ? who(current.invitedBy) : null },
    { label: 'Creada', value: current.createdAt ? formatDateTime(current.createdAt) : null },
    { label: 'Vence', value: current.expiresAt ? formatDateTime(current.expiresAt) : null },
    { label: 'Reenvíos', value: `${current.resendCount} de ${MAX_RESENDS}` },
    { label: 'Último envío', value: current.lastSentAt ? formatDateTime(current.lastSentAt) : null },
    { label: 'Aceptada', value: outcome(current.acceptedAt, current.acceptedBy) },
    { label: 'Revocada', value: outcome(current.revokedAt, current.revokedBy) },
    { label: 'Rechazada', value: outcome(current.declinedAt, current.declinedBy) },
  ].filter((item) => item.value !== null)

  const actions = actor ? getInvitationActions(actor, current, now) : null
  return (
    <Modal open title={current.email} onClose={onClose}
      footer={(
        <Actions>
          {actions && <InvitationActionButtons invitation={current} actions={actions} onResend={onResend} onRevoke={onRevoke} />}
          <Button variant="secondary" onClick={onClose}>Cerrar</Button>
        </Actions>
      )}>
      <p style={{ margin: '0 0 16px', display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
        <InvitationStatusBadge status={current.status} /> <RoleBadge role={current.role} />
      </p>
      {error && !gone ? (
        <Alert variant="error">
          <p>{getErrorMessage(error)}</p>
          <Button variant="link" onClick={() => void refetch()}>Reintentar</Button>
        </Alert>
      ) : isFetching && !data ? <Spinner /> : <DetailList items={items} />}
    </Modal>
  )
}

type ActionDialogProps = {
  companyId: number
  invitation: InvitationDetailBody
  onClose: () => void
  /** Cierra el diálogo y muestra el aviso en la pestaña. */
  onDone: (notice: Notice) => void
}

/** Revocar es idempotente: tras un 504 se ofrece "Reintentar" (sin hacerlo solo). */
export function RevokeInvitationDialog({ companyId, invitation, onClose, onDone }: ActionDialogProps) {
  const [revoke, { isLoading }] = useRevokeInvitationMutation()
  const refresh = useRefreshInvitations()
  const [error, setError] = useState<string | null>(null)
  const [uncertain, setUncertain] = useState(false)

  async function confirm() {
    setError(null)
    try {
      await revoke({ companyId, invitationId: invitation.id }).unwrap()
      onDone({ variant: 'success', text: 'Invitación revocada.' })
    } catch (caught) {
      if (isUncertainWrite(caught)) {
        setUncertain(true)
        setError('No pudimos confirmar la respuesta.')
      } else if (isApiError(caught) && caught.status === 400) {
        refresh()
        onDone({ variant: 'error', text: 'La invitación ya fue aceptada o venció; no se puede revocar.' })
      } else if (isApiError(caught) && caught.status === 404) {
        refresh()
        onDone({ variant: 'error', text: GONE })
      } else if (isApiError(caught) && caught.status === 403) {
        setError('No puedes revocar invitaciones con ese rol.')
      } else {
        setError(getErrorMessage(caught))
      }
    }
  }

  return (
    <ConfirmDialog open danger title="Revocar invitación" loading={isLoading} error={error}
      description={<p>¿Revocar la invitación de {invitation.email}? El enlace dejará de funcionar y tendrás que enviar una nueva si cambias de opinión.</p>}
      confirmLabel={uncertain ? 'Reintentar' : 'Revocar invitación'} onConfirm={() => void confirm()} onCancel={onClose} />
  )
}

/** El 429 del máximo trae este texto; el de la espera, otro. */
function isMaxResendsError(error: unknown): boolean {
  return isApiError(error) && error.status === 429 && /m[aá]ximo/i.test(error.detail ?? error.message)
}

/**
 * Reenviar nunca se reintenta solo: cada envío rota el token y gasta uno de los 5 reenvíos. Si se agotaron, se ofrece
 * revocar y crear una invitación nueva con el mismo correo y rol.
 */
export function ResendInvitationDialog({ companyId, invitation, onClose, onDone, onReplace }: ActionDialogProps & {
  /** Tras revocar por agotar los reenvíos: abre "Invitar usuario" prellenado. */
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
      onDone({ variant: 'success', text: `Invitación reenviada a ${invitation.email}.` })
    } catch (caught) {
      if (isUncertainWrite(caught)) {
        refresh()
        onDone({ variant: 'error', text: 'No pudimos confirmar el reenvío. Actualizamos la lista para que verifiques.' })
      } else if (isMaxResendsError(caught)) {
        setMaxReached(true)
        setError(getErrorMessage(caught))
      } else if (isApiError(caught) && caught.status === 429) {
        // Espera: se refresca la invitación para recalcular cuándo vuelve a estar disponible.
        refresh()
        onDone({ variant: 'error', text: getErrorMessage(caught) })
      } else if (isApiError(caught) && caught.status === 400) {
        refresh()
        onDone({ variant: 'error', text: 'Esta invitación ya no está pendiente.' })
      } else if (isApiError(caught) && caught.status === 403) {
        setError('No puedes reenviar invitaciones con ese rol.')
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
      setError(isUncertainWrite(caught) ? 'No pudimos confirmar la respuesta.' : getErrorMessage(caught, { 403: 'No puedes revocar invitaciones con ese rol.', 404: GONE }))
    }
  }

  return (
    <ConfirmDialog open title="Reenviar invitación" loading={resendState.isLoading || revokeState.isLoading} error={error}
      danger={maxReached}
      description={(
        <>
          <p>Se enviará un correo nuevo a {invitation.email}. El enlace anterior dejará de funcionar y la invitación vencerá en 48 horas.</p>
          <p>Reenvíos: {invitation.resendCount} de {MAX_RESENDS}</p>
        </>
      )}
      confirmLabel={maxReached ? 'Revocar y crear una nueva' : 'Reenviar'}
      onConfirm={() => void (maxReached ? revokeAndReplace() : confirmResend())} onCancel={onClose} />
  )
}
