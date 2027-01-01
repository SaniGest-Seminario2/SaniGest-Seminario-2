import type { Role } from '@/types/membership'
import { getAssignableRoles } from './memberPolicy'
import type { InvitationDetailBody } from '@/types/team'

/** The backend's limits for resending (company-service). */
export const MAX_RESENDS = 5
export const RESEND_COOLDOWN_MS = 60_000

export type InvitationActions = {
  canRevoke: boolean
  canResend: boolean
  resendBlockedReason?: 'cooldown' | 'max'
  /** Seconds left, with `resendBlockedReason === 'cooldown'`. */
  cooldownSeconds?: number
}

type InvitationActor = { role: Role | null | undefined; permissions: readonly string[] }

type PolicyInvitation = Pick<InvitationDetailBody, 'status' | 'role' | 'expiresAt' | 'resendCount' | 'lastSentAt' | 'createdAt'>

/** From when it can be resent: 60 s after the last send (or after the creation if it was never resent). */
export function resendAvailableAt(invitation: Pick<InvitationDetailBody, 'lastSentAt' | 'createdAt'>): Date {
  const base = Date.parse(invitation.lastSentAt ?? invitation.createdAt ?? '')
  return new Date((Number.isNaN(base) ? 0 : base) + RESEND_COOLDOWN_MS)
}

/**
 * Replica of the backend's rules, only to decide what to show (the backend is still the authority). Only a pending
 * and valid invitation accepts actions, and only if the actor could assign its role: an ADMIN does not manage ADMIN
 * invitations.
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
