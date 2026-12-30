import { skipToken } from '@reduxjs/toolkit/query'
import { useAppSelector } from '@/app/hooks'
import type { Permission } from '@/shared/types/permissions'
import { isApiError } from '@/shared/api'
import type { EffectivePermissionsBody, Role } from '@/shared/types/session'
import { selectActiveCompanyId } from './activeCompanySlice'
import { useGetMyPermissionsQuery } from './permissionsApi'

/**
 * Permissions of the active company, or null while they load or if there is an error. Any response from another
 * company is discarded: when the company changes, what was allowed in the previous one must not stay visible, not
 * even for an instant.
 *
 * RTK Query keeps the last data even if a reload fails. With a 403 (membership suspended or removed) it is
 * discarded; with a network failure it is kept: it is not a revocation, and the server authorizes anyway.
 */
export function useActivePermissions(): { permissions: EffectivePermissionsBody | null; isLoading: boolean; isError: boolean } {
  const companyId = useAppSelector(selectActiveCompanyId)
  const { data, error, isError } = useGetMyPermissionsQuery(companyId ?? skipToken)
  const revoked = isApiError(error) && error.status === 403
  const permissions = !revoked && data !== undefined && companyId !== null && data.companyId === companyId ? data : null
  return { permissions, isLoading: companyId !== null && permissions === null && !isError, isError }
}

/**
 * True only if the active membership has **all** the permissions. It is denied by default: while they load, with an
 * error or with an empty list (asking for "no permission" is almost certainly a mistake of the caller). The UI only
 * hides; the backend is still the authority.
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

/** True if it has **any** of the permissions (e.g. a module with several tabs). Empty list ⇒ false. */
export function useAnyPermission(permissions: readonly Permission[]): boolean {
  const { permissions: effective } = useActivePermissions()
  if (effective === null) return false
  const granted = new Set(effective.permissions)
  return permissions.some((p) => granted.has(p))
}

export function useRole(): Role | null {
  return useActivePermissions().permissions?.role ?? null
}
