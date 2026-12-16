import { describe, expect, it } from 'vitest'
import { getInvitationActions, resendAvailableAt } from './invitationPolicy'
import type { InvitationDetailBody } from './types'

const NOW = new Date('2026-12-16T12:00:00Z')
const ALL = ['INVITATIONS_REVOKE', 'INVITATIONS_RESEND']
const ago = (seconds: number) => new Date(NOW.getTime() - seconds * 1000).toISOString()

function invitation(overrides: Partial<InvitationDetailBody> = {}): InvitationDetailBody {
  return {
    id: 'i1', companyId: 1, email: 'a@b.do', role: 'CASHIER', status: 'PENDING', invitedBy: 'u1',
    createdAt: ago(3600), expiresAt: '2026-12-17T12:00:00Z', updatedAt: null, resendCount: 0, lastSentAt: ago(120),
    acceptedAt: null, acceptedBy: null, revokedAt: null, revokedBy: null, declinedAt: null, declinedBy: null, ...overrides,
  }
}

describe('getInvitationActions', () => {
  it.each([
    ['pendiente y vigente, con permisos', 'OWNER', ALL, {}, { canRevoke: true, canResend: true }],
    ['aceptada', 'OWNER', ALL, { status: 'ACCEPTED' }, { canRevoke: false, canResend: false }],
    ['revocada', 'OWNER', ALL, { status: 'REVOKED' }, { canRevoke: false, canResend: false }],
    ['vencida por fecha aunque siga PENDING', 'OWNER', ALL, { expiresAt: ago(1) }, { canRevoke: false, canResend: false }],
    ['sin permisos', 'OWNER', [], {}, { canRevoke: false, canResend: false }],
    ['solo revocar', 'OWNER', ['INVITATIONS_REVOKE'], {}, { canRevoke: true, canResend: false }],
    ['solo reenviar', 'OWNER', ['INVITATIONS_RESEND'], {}, { canRevoke: false, canResend: true }],
    ['ADMIN frente a invitación de ADMIN', 'ADMIN', ALL, { role: 'ADMIN' }, { canRevoke: false, canResend: false }],
    ['ADMIN frente a rol operativo', 'ADMIN', ALL, {}, { canRevoke: true, canResend: true }],
    ['rol sin delegación (VIEWER)', 'VIEWER', ALL, {}, { canRevoke: false, canResend: false }],
    ['resendCount 4', 'OWNER', ALL, { resendCount: 4 }, { canRevoke: true, canResend: true }],
    ['resendCount 5', 'OWNER', ALL, { resendCount: 5 }, { canRevoke: true, canResend: false, resendBlockedReason: 'max' }],
    ['espera de 59 s', 'OWNER', ALL, { lastSentAt: ago(59) }, { canRevoke: true, canResend: false, resendBlockedReason: 'cooldown', cooldownSeconds: 1 }],
    ['espera de 60 s', 'OWNER', ALL, { lastSentAt: ago(60) }, { canRevoke: true, canResend: true }],
    ['lastSentAt null: cuenta desde createdAt (30 s)', 'OWNER', ALL, { lastSentAt: null, createdAt: ago(30) },
      { canRevoke: true, canResend: false, resendBlockedReason: 'cooldown', cooldownSeconds: 30 }],
    ['lastSentAt null y creada hace 1 h', 'OWNER', ALL, { lastSentAt: null }, { canRevoke: true, canResend: true }],
  ] as const)('%s', (_name, role, permissions, overrides, expected) => {
    expect(getInvitationActions({ role, permissions }, invitation(overrides as Partial<InvitationDetailBody>), NOW)).toEqual(expected)
  })
})

describe('resendAvailableAt', () => {
  it('60 s después del último envío, o de la creación', () => {
    expect(resendAvailableAt({ lastSentAt: '2026-12-16T12:00:00Z', createdAt: '2026-12-16T11:00:00Z' }).toISOString()).toBe('2026-12-16T12:01:00.000Z')
    expect(resendAvailableAt({ lastSentAt: null, createdAt: '2026-12-16T11:00:00Z' }).toISOString()).toBe('2026-12-16T11:01:00.000Z')
  })
})
