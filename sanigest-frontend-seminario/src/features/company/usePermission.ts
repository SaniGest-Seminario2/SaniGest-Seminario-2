import { skipToken } from '@reduxjs/toolkit/query'
import { useAppSelector } from '@/app/hooks'
import type { Permission } from '@/shared/types/permissions'
import { isApiError } from '@/shared/api'
import type { EffectivePermissionsBody, Role } from '@/shared/types/session'
import { selectActiveCompanyId } from './activeCompanySlice'
import { useGetMyPermissionsQuery } from './permissionsApi'

/**
 * Permisos de la empresa activa, o null mientras cargan o si hay error. Se descarta cualquier respuesta de otra
 * empresa: al cambiar de empresa no debe quedar visible, ni por un instante, lo permitido en la anterior.
 *
 * RTK Query conserva los últimos datos aunque una recarga falle. Con un 403 (membresía suspendida o dada de baja) se
 * descartan; con un fallo de red se mantienen: no es una revocación, y el servidor autoriza de todos modos.
 */
export function useActivePermissions(): { permissions: EffectivePermissionsBody | null; isLoading: boolean; isError: boolean } {
  const companyId = useAppSelector(selectActiveCompanyId)
  const { data, error, isError } = useGetMyPermissionsQuery(companyId ?? skipToken)
  const revoked = isApiError(error) && error.status === 403
  const permissions = !revoked && data !== undefined && companyId !== null && data.companyId === companyId ? data : null
  return { permissions, isLoading: companyId !== null && permissions === null && !isError, isError }
}

/**
 * True solo si la membresía activa tiene **todos** los permisos. Se deniega por defecto: mientras cargan, con error o
 * con una lista vacía (pedir "ningún permiso" casi seguro es un error del que llama). La UI solo oculta; el backend
 * sigue siendo la autoridad.
 */
export function usePermission(permission: Permission | readonly Permission[]): boolean {
  const { permissions } = useActivePermissions()
  const required = typeof permission === 'string' ? [permission] : permission
  if (permissions === null || required.length === 0) {
    return false
  }
  const granted = new Set(permissions.permissions)
  return required.every((p) => granted.has(p))
}

/** True si tiene **alguno** de los permisos (p. ej. un módulo con varias pestañas). Lista vacía ⇒ false. */
export function useAnyPermission(permissions: readonly Permission[]): boolean {
  const { permissions: effective } = useActivePermissions()
  if (effective === null) return false
  const granted = new Set(effective.permissions)
  return permissions.some((p) => granted.has(p))
}

export function useRole(): Role | null {
  return useActivePermissions().permissions?.role ?? null
}
