import type { Permission } from '@/types/permissions'
import type { Role } from '@/types/membership'
import type { MembershipBody } from '@/types/team'

/**
 * Replica of Company Service's member administration rules (MembershipManagementPolicy and
 * CompanyRoleDelegationPolicy), only to decide which actions to show. The UI only hides: the backend is still the
 * authority and rejects what does not correspond.
 */

export const OPERATIONAL_ROLES = ['BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'] as const satisfies readonly Role[]

export type MemberAction = 'changeRole' | 'suspend' | 'reactivate' | 'remove' | 'transferOwnership'

export type MemberActor = { userId: string; role: Role; permissions: readonly string[] }

/** OWNER is never assigned by delegation (only by transfer). Only the OWNER assigns ADMIN. */
export function getAssignableRoles(actorRole: Role | null | undefined): Role[] {
  switch (actorRole) {
    case 'OWNER': return ['ADMIN', ...OPERATIONAL_ROLES]
    case 'ADMIN': return [...OPERATIONAL_ROLES]
    default: return []
  }
}

/** OWNER manages everyone (except themselves); ADMIN, only operational roles; the others, nobody. */
function canManage(actorRole: Role, targetRole: Role): boolean {
  if (targetRole === 'OWNER') return false
  if (actorRole === 'OWNER') return true
  if (actorRole === 'ADMIN') return (OPERATIONAL_ROLES as readonly Role[]).includes(targetRole)
  return false
}

export function getMemberActions(actor: MemberActor, target: MembershipBody): MemberAction[] {
  const hasPermission = (permission: Permission) => actor.permissions.includes(permission)
  // 1. Nobody manages themselves. 6. A removed member has no actions (they come back with an invitation).
  if (target.userId === actor.userId || target.status === 'INACTIVE') return []

  const actions: MemberAction[] = []
  // 2 and 3. The OWNER cannot be managed; the rest depends on the actor's role against the target's.
  if (canManage(actor.role, target.role)) {
    // 4. Change role only if there is a role to move them to (different from the current one).
    if (hasPermission('MEMBERS_UPDATE_ROLE') && getAssignableRoles(actor.role).some((role) => role !== target.role)) {
      actions.push('changeRole')
    }
    if (hasPermission('MEMBERS_UPDATE_STATUS')) actions.push(target.status === 'ACTIVE' ? 'suspend' : 'reactivate')
    if (hasPermission('MEMBERS_REMOVE')) actions.push('remove')
  }
  // 5. Transfer: OWNER actor with the permission and ACTIVE target.
  if (actor.role === 'OWNER' && hasPermission('COMPANY_OWNERSHIP_TRANSFER') && target.status === 'ACTIVE') {
    actions.push('transferOwnership')
  }
  return actions
}
