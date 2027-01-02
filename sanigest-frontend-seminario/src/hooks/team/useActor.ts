import { useActivePermissions } from '@/hooks/company/usePermission'
import { useGetMeQuery } from '@/apis/session/sessionApi'
import type { MemberActor } from '@/services/team/memberPolicy'

/** The current user with respect to the active company, or null while their profile or their permissions load. */
export function useActor(): MemberActor | null {
  const { data: me } = useGetMeQuery()
  const { permissions } = useActivePermissions()
  if (!me || !permissions) return null
  return { userId: me.id, role: permissions.role, permissions: permissions.permissions }
}
