import type { Permission } from '@/shared/types/permissions'
import type { Role } from '@/shared/types/session'
import type { MembershipBody } from './types'

/**
 * Réplica de las reglas de administración de miembros de Company Service (MembershipManagementPolicy y
 * CompanyRoleDelegationPolicy), solo para decidir qué acciones mostrar. La UI solo oculta: el backend sigue siendo
 * la autoridad y rechaza lo que no corresponda.
 */

export const OPERATIONAL_ROLES = ['BILLER', 'CASHIER', 'SELLER', 'PURCHASING_MANAGER', 'ACCOUNTANT', 'VIEWER'] as const satisfies readonly Role[]

export type MemberAction = 'changeRole' | 'suspend' | 'reactivate' | 'remove' | 'transferOwnership'

export type Actor = { userId: string; role: Role; permissions: readonly string[] }

/** OWNER nunca se asigna por delegación (solo por transferencia). Solo el OWNER asigna ADMIN. */
export function getAssignableRoles(actorRole: Role | null | undefined): Role[] {
  switch (actorRole) {
    case 'OWNER': return ['ADMIN', ...OPERATIONAL_ROLES]
    case 'ADMIN': return [...OPERATIONAL_ROLES]
    default: return []
  }
}

/** OWNER administra a todos (salvo a sí mismo); ADMIN, solo a roles operativos; los demás, a nadie. */
function canManage(actorRole: Role, targetRole: Role): boolean {
  if (targetRole === 'OWNER') return false
  if (actorRole === 'OWNER') return true
  if (actorRole === 'ADMIN') return (OPERATIONAL_ROLES as readonly Role[]).includes(targetRole)
  return false
}

export function getMemberActions(actor: Actor, target: MembershipBody): MemberAction[] {
  const has = (permission: Permission) => actor.permissions.includes(permission)
  // 1. Nadie se administra a sí mismo. 6. Un miembro dado de baja no tiene acciones (vuelve con una invitación).
  if (target.userId === actor.userId || target.status === 'INACTIVE') return []

  const actions: MemberAction[] = []
  // 2 y 3. El OWNER no es administrable; el resto depende del rol del actor frente al del destino.
  if (canManage(actor.role, target.role)) {
    // 4. Cambiar de rol solo si hay a qué rol llevarlo (distinto del actual).
    if (has('MEMBERS_UPDATE_ROLE') && getAssignableRoles(actor.role).some((r) => r !== target.role)) {
      actions.push('changeRole')
    }
    if (has('MEMBERS_UPDATE_STATUS')) actions.push(target.status === 'ACTIVE' ? 'suspend' : 'reactivate')
    if (has('MEMBERS_REMOVE')) actions.push('remove')
  }
  // 5. Transferir: actor OWNER con el permiso y destino ACTIVE.
  if (actor.role === 'OWNER' && has('COMPANY_OWNERSHIP_TRANSFER') && target.status === 'ACTIVE') {
    actions.push('transferOwnership')
  }
  return actions
}
