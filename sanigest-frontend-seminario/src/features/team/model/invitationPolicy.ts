import type { Role } from '@/shared/types/session'
import { getAssignableRoles } from './memberPolicy'
import type { InvitationDetailBody } from './types'

/** Límites del backend para reenviar (company-service). */
export const MAX_RESENDS = 5
export const RESEND_COOLDOWN_MS = 60_000

export type InvitationActions = {
  canRevoke: boolean
  canResend: boolean
  resendBlockedReason?: 'cooldown' | 'max'
  /** Segundos que faltan, con `resendBlockedReason === 'cooldown'`. */
  cooldownSeconds?: number
}

type InvitationActor = { role: Role | null | undefined; permissions: readonly string[] }

type PolicyInvitation = Pick<InvitationDetailBody, 'status' | 'role' | 'expiresAt' | 'resendCount' | 'lastSentAt' | 'createdAt'>

/** Desde cuándo se puede reenviar: 60 s después del último envío (o de la creación si nunca se reenvió). */
export function resendAvailableAt(invitation: Pick<InvitationDetailBody, 'lastSentAt' | 'createdAt'>): Date {
  const base = Date.parse(invitation.lastSentAt ?? invitation.createdAt ?? '')
  return new Date((Number.isNaN(base) ? 0 : base) + RESEND_COOLDOWN_MS)
}

/**
 * Réplica de las reglas del backend, solo para decidir qué mostrar (el backend sigue siendo la autoridad). Solo una
 * invitación pendiente y vigente admite acciones, y solo si el actor podría asignar su rol: un ADMIN no administra
 * invitaciones de ADMIN.
 */
export function getInvitationActions(actor: InvitationActor, invitation: PolicyInvitation, now: Date): InvitationActions {
  const none: InvitationActions = { canRevoke: false, canResend: false }
  const expiresAt = Date.parse(invitation.expiresAt ?? '')
  if (invitation.status !== 'PENDING' || Number.isNaN(expiresAt) || expiresAt <= now.getTime()) return none
  if (!getAssignableRoles(actor.role).includes(invitation.role)) return none

  const canRevoke = actor.permissions.includes('INVITATIONS_REVOKE')
  if (!actor.permissions.includes('INVITATIONS_RESEND')) return { canRevoke, canResend: false }
  if (invitation.resendCount >= MAX_RESENDS) return { canRevoke, canResend: false, resendBlockedReason: 'max' }
  const remaining = resendAvailableAt(invitation).getTime() - now.getTime()
  if (remaining > 0) {
    return { canRevoke, canResend: false, resendBlockedReason: 'cooldown', cooldownSeconds: Math.ceil(remaining / 1000) }
  }
  return { canRevoke, canResend: true }
}
