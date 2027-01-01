import { describe, expect, it } from 'vitest'
import type { Role } from '@/types/membership'
import { getAssignableRoles, getMemberActions, type MemberActor } from './memberPolicy'
import type { MembershipBody } from '@/types/team'

const ALL = ['MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE', 'COMPANY_OWNERSHIP_TRANSFER']
const ADMIN_PERMS = ['MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE']

const owner: MemberActor = { userId: 'owner', role: 'OWNER', permissions: ALL }
const admin: MemberActor = { userId: 'admin', role: 'ADMIN', permissions: ADMIN_PERMS }

function createMember(role: Role, status: MembershipBody['status'] = 'ACTIVE', userId = 'target'): MembershipBody {
  return { membershipId: `m-${userId}`, companyId: 1, userId, role, status, joinedAt: '2026-01-10T14:00:00Z', updatedAt: '2026-01-10T14:00:00Z',
    firstName: null, lastName: null, email: null }
}

describe('getMemberActions', () => {
  it.each<[string, MemberActor, MembershipBody, string[]]>([
    // 1. Nobody manages themselves.
    ['OWNER on themselves', owner, createMember('OWNER', 'ACTIVE', 'owner'), []],
    ['ADMIN on themselves', admin, createMember('ADMIN', 'ACTIVE', 'admin'), []],
    // 2. The OWNER is not managed (not even by an ADMIN with all the permissions).
    ['ADMIN on the OWNER', admin, createMember('OWNER'), []],
    // 3. OWNER manages everyone.
    ['OWNER on an active ADMIN', owner, createMember('ADMIN'), ['changeRole', 'suspend', 'remove', 'transferOwnership']],
    ['OWNER on an active CASHIER', owner, createMember('CASHIER'), ['changeRole', 'suspend', 'remove', 'transferOwnership']],
    // 3. ADMIN only operational roles.
    ['ADMIN on another ADMIN', admin, createMember('ADMIN'), []],
    ['ADMIN on an active VIEWER', admin, createMember('VIEWER'), ['changeRole', 'suspend', 'remove']],
    // 3. The operational roles manage nobody, even if they had permissions.
    ['BILLER on a CASHIER', { userId: 'b', role: 'BILLER', permissions: ALL }, createMember('CASHIER'), []],
    // 5. Suspend or reactivate according to the status.
    ['OWNER on a suspended member', owner, createMember('BILLER', 'SUSPENDED'), ['changeRole', 'reactivate', 'remove']],
    // 5. Each action requires its permission.
    ['ADMIN without MEMBERS_UPDATE_ROLE', { ...admin, permissions: ['MEMBERS_UPDATE_STATUS'] }, createMember('CASHIER'), ['suspend']],
    ['ADMIN with only MEMBERS_REMOVE', { ...admin, permissions: ['MEMBERS_REMOVE'] }, createMember('CASHIER'), ['remove']],
    // 5. Transfer: OWNER with the permission, ACTIVE target.
    ['OWNER without COMPANY_OWNERSHIP_TRANSFER', { ...owner, permissions: ADMIN_PERMS }, createMember('ADMIN'), ['changeRole', 'suspend', 'remove']],
    ['ADMIN with COMPANY_OWNERSHIP_TRANSFER', { ...admin, permissions: [...ADMIN_PERMS, 'COMPANY_OWNERSHIP_TRANSFER'] }, createMember('CASHIER'), ['changeRole', 'suspend', 'remove']],
    // 6. An INACTIVE one has no actions.
    ['OWNER on a removed member', owner, createMember('CASHIER', 'INACTIVE'), []],
  ])('%s', (_name, actor, target, expected) => {
    expect(getMemberActions(actor, target)).toEqual(expected)
  })
})

describe('getAssignableRoles', () => {
  it('OWNER assigns ADMIN and operational roles; never OWNER', () => {
    expect(getAssignableRoles('OWNER')).toEqual(['ADMIN', 'BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'])
  })

  it('ADMIN only operational roles', () => {
    expect(getAssignableRoles('ADMIN')).toEqual(['BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'])
  })

  it.each<Role | null>(['BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER', null])('%s assigns nothing', (role) => {
    expect(getAssignableRoles(role)).toEqual([])
  })
})
