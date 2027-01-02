import type { ReactNode } from 'react'
import type { Permission } from '@/types/permissions'
import { usePermission } from '@/hooks/company/usePermission'

type CanProps = {
  permission: Permission | readonly Permission[]
  children: ReactNode
  fallback?: ReactNode
}

/** Shows `children` only with all the permissions. It only hides: the backend is still the authority. */
export function Can({ permission, children, fallback = null }: CanProps) {
  return usePermission(permission) ? children : fallback
}
