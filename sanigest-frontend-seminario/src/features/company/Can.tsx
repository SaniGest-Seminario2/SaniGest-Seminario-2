import type { ReactNode } from 'react'
import type { Permission } from '@/shared/types/permissions'
import { usePermission } from './usePermission'

type CanProps = {
  permission: Permission | readonly Permission[]
  children: ReactNode
  fallback?: ReactNode
}

/** Muestra `children` solo con todos los permisos. Solo oculta: el backend sigue siendo la autoridad. */
export function Can({ permission, children, fallback = null }: CanProps) {
  return usePermission(permission) ? children : fallback
}
