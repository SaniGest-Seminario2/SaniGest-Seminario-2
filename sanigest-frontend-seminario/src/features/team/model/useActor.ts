import { useActivePermissions } from '@/features/company/usePermission'
import { useGetMeQuery } from '@/features/session/sessionApi'
import type { Actor } from './memberPolicy'

/** El usuario actual frente a la empresa activa, o null mientras cargan su perfil o sus permisos. */
export function useActor(): Actor | null {
  const { data: me } = useGetMeQuery()
  const { permissions } = useActivePermissions()
  if (!me || !permissions) return null
  return { userId: me.id, role: permissions.role, permissions: permissions.permissions }
}
