import { describe, expect, it } from 'vitest'
import type { Role } from '@/shared/types/session'
import { getAssignableRoles, getMemberActions, type Actor } from './memberPolicy'
import type { MembershipBody } from './types'

const ALL = ['MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE', 'COMPANY_OWNERSHIP_TRANSFER']
const ADMIN_PERMS = ['MEMBERS_UPDATE_ROLE', 'MEMBERS_UPDATE_STATUS', 'MEMBERS_REMOVE']

const owner: Actor = { userId: 'owner', role: 'OWNER', permissions: ALL }
const admin: Actor = { userId: 'admin', role: 'ADMIN', permissions: ADMIN_PERMS }

function member(role: Role, status: MembershipBody['status'] = 'ACTIVE', userId = 'target'): MembershipBody {
  return { membershipId: `m-${userId}`, companyId: 1, userId, role, status, joinedAt: null, updatedAt: null }
}

describe('getMemberActions', () => {
  it.each<[string, Actor, MembershipBody, string[]]>([
    // 1. Nobody manages themselves.
    ['OWNER sobre sí mismo', owner, member('OWNER', 'ACTIVE', 'owner'), []],
    ['ADMIN sobre sí mismo', admin, member('ADMIN', 'ACTIVE', 'admin'), []],
    // 2. The OWNER is not managed (not even by an ADMIN with all the permissions).
    ['ADMIN sobre el OWNER', admin, member('OWNER'), []],
    // 3. OWNER manages everyone.
    ['OWNER sobre ADMIN activo', owner, member('ADMIN'), ['changeRole', 'suspend', 'remove', 'transferOwnership']],
    ['OWNER sobre CASHIER activo', owner, member('CASHIER'), ['changeRole', 'suspend', 'remove', 'transferOwnership']],
    // 3. ADMIN only operational roles.
    ['ADMIN sobre otro ADMIN', admin, member('ADMIN'), []],
    ['ADMIN sobre VIEWER activo', admin, member('VIEWER'), ['changeRole', 'suspend', 'remove']],
    // 3. The operational roles manage nobody, even if they had permissions.
    ['BILLER sobre CASHIER', { userId: 'b', role: 'BILLER', permissions: ALL }, member('CASHIER'), []],
    // 5. Suspend or reactivate according to the status.
    ['OWNER sobre suspendido', owner, member('BILLER', 'SUSPENDED'), ['changeRole', 'reactivate', 'remove']],
    // 5. Each action requires its permission.
    ['ADMIN sin MEMBERS_UPDATE_ROLE', { ...admin, permissions: ['MEMBERS_UPDATE_STATUS'] }, member('CASHIER'), ['suspend']],
    ['ADMIN solo con MEMBERS_REMOVE', { ...admin, permissions: ['MEMBERS_REMOVE'] }, member('CASHIER'), ['remove']],
    // 5. Transfer: OWNER with the permission, ACTIVE target.
    ['OWNER sin COMPANY_OWNERSHIP_TRANSFER', { ...owner, permissions: ADMIN_PERMS }, member('ADMIN'), ['changeRole', 'suspend', 'remove']],
    ['ADMIN con COMPANY_OWNERSHIP_TRANSFER', { ...admin, permissions: [...ADMIN_PERMS, 'COMPANY_OWNERSHIP_TRANSFER'] }, member('CASHIER'), ['changeRole', 'suspend', 'remove']],
    // 6. An INACTIVE one has no actions.
    ['OWNER sobre dado de baja', owner, member('CASHIER', 'INACTIVE'), []],
  ])('%s', (_name, actor, target, expected) => {
    expect(getMemberActions(actor, target)).toEqual(expected)
  })
})

describe('getAssignableRoles', () => {
  it('OWNER asigna ADMIN y operativos; nunca OWNER', () => {
    expect(getAssignableRoles('OWNER')).toEqual(['ADMIN', 'BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'])
  })

  it('ADMIN solo operativos', () => {
    expect(getAssignableRoles('ADMIN')).toEqual(['BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'])
  })

  it.each<Role | null>(['BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER', null])('%s no asigna nada', (role) => {
    expect(getAssignableRoles(role)).toEqual([])
  })
})
