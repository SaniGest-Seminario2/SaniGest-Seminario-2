import { describe, expect, it } from 'vitest'
import { getInvitationActions, resendAvailableAt } from './invitationPolicy'
import type { InvitationDetailBody } from '@/types/team'

const NOW = new Date('2026-12-16T12:00:00Z')
const ALL = ['INVITATIONS_REVOKE', 'INVITATIONS_RESEND']
const secondsAgo = (seconds: number) => new Date(NOW.getTime() - seconds * 1000).toISOString()

function createInvitation(overrides: Partial<InvitationDetailBody> = {}): InvitationDetailBody {
  return {
    id: 'i1', companyId: 1, email: 'a@b.do', role: 'CASHIER', status: 'PENDING', invitedBy: 'u1',
    createdAt: secondsAgo(3600), expiresAt: '2026-12-17T12:00:00Z', updatedAt: secondsAgo(3600), resendCount: 0, lastSentAt: secondsAgo(120),
    acceptedAt: null, acceptedBy: null, revokedAt: null, revokedBy: null, declinedAt: null, declinedBy: null, ...overrides,
  }
}

describe('getInvitationActions', () => {
  it.each([
    ['pending and valid, with permissions', 'OWNER', ALL, {}, { canRevoke: true, canResend: true }],
    ['accepted', 'OWNER', ALL, { status: 'ACCEPTED' }, { canRevoke: false, canResend: false }],
    ['revoked', 'OWNER', ALL, { status: 'REVOKED' }, { canRevoke: false, canResend: false }],
    ['expired by date even if still PENDING', 'OWNER', ALL, { expiresAt: secondsAgo(1) }, { canRevoke: false, canResend: false }],
    ['without permissions', 'OWNER', [], {}, { canRevoke: false, canResend: false }],
    ['only revoke', 'OWNER', ['INVITATIONS_REVOKE'], {}, { canRevoke: true, canResend: false }],
    ['only resend', 'OWNER', ['INVITATIONS_RESEND'], {}, { canRevoke: false, canResend: true }],
    ['ADMIN facing an ADMIN invitation', 'ADMIN', ALL, { role: 'ADMIN' }, { canRevoke: false, canResend: false }],
    ['ADMIN facing an operational role', 'ADMIN', ALL, {}, { canRevoke: true, canResend: true }],
    ['role without delegation (VIEWER)', 'VIEWER', ALL, {}, { canRevoke: false, canResend: false }],
    ['resendCount 4', 'OWNER', ALL, { resendCount: 4 }, { canRevoke: true, canResend: true }],
    ['resendCount 5', 'OWNER', ALL, { resendCount: 5 }, { canRevoke: true, canResend: false, resendBlockedReason: 'max' }],
    ['59 s wait', 'OWNER', ALL, { lastSentAt: secondsAgo(59) }, { canRevoke: true, canResend: false, resendBlockedReason: 'cooldown', cooldownSeconds: 1 }],
    ['60 s wait', 'OWNER', ALL, { lastSentAt: secondsAgo(60) }, { canRevoke: true, canResend: true }],
    ['lastSentAt null: counts from createdAt (30 s)', 'OWNER', ALL, { lastSentAt: null, createdAt: secondsAgo(30) },
      { canRevoke: true, canResend: false, resendBlockedReason: 'cooldown', cooldownSeconds: 30 }],
    ['lastSentAt null and created 1 h ago', 'OWNER', ALL, { lastSentAt: null }, { canRevoke: true, canResend: true }],
  ] as const)('%s', (_name, role, permissions, overrides, expected) => {
    expect(getInvitationActions({ role, permissions }, createInvitation(overrides as Partial<InvitationDetailBody>), NOW)).toEqual(expected)
  })
})

describe('resendAvailableAt', () => {
  it('60 s after the last send, or after creation', () => {
    expect(resendAvailableAt({ lastSentAt: '2026-12-16T12:00:00Z', createdAt: '2026-12-16T11:00:00Z' }).toISOString()).toBe('2026-12-16T12:01:00.000Z')
    expect(resendAvailableAt({ lastSentAt: null, createdAt: '2026-12-16T11:00:00Z' }).toISOString()).toBe('2026-12-16T11:01:00.000Z')
  })
})
