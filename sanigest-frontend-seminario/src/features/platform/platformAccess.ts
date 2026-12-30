import { useAppSelector } from '@/app/hooks'
import { selectAccessToken, type AuthState } from '@/features/auth/authSlice'

/**
 * Access to the platform panel, only for SaniGest's owners. It is read from the token to decide what is shown; the
 * backend is the one that authorizes (docs/platform-panel.md), with the same two conditions.
 * - `code-required`: has the role, but this session did not go through the verification code.
 */
export type PlatformAccess = 'none' | 'code-required' | 'granted'

export function platformAccessOf(token: string | null): PlatformAccess {
  const claims = readClaims(token)
  const roles = (claims.realm_access as { roles?: unknown } | undefined)?.roles
  if (!Array.isArray(roles) || !roles.includes('PLATFORM_ADMIN')) return 'none'
  return Array.isArray(claims.amr) && claims.amr.includes('otp') ? 'granted' : 'code-required'
}

function readClaims(token: string | null): Record<string, unknown> {
  try {
    const payload = (token ?? '').split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const claims: unknown = JSON.parse(atob(payload))
    return typeof claims === 'object' && claims !== null ? claims as Record<string, unknown> : {}
  } catch {
    return {}
  }
}

export const selectPlatformAccess = (state: { auth: AuthState }) => platformAccessOf(selectAccessToken(state))
export const usePlatformAccess = () => useAppSelector(selectPlatformAccess)

/**
 * The tab is in the panel. Keycloak always returns to `/`: with this, reloading or logging in again goes back to the
 * panel and not to the welcome page.
 */
const KEY = 'sanigest.platform'

export function isInPlatform(): boolean {
  try {
    return globalThis.sessionStorage?.getItem(KEY) === '1'
  } catch {
    return false
  }
}

export function setInPlatform(inside: boolean): void {
  try {
    if (inside) globalThis.sessionStorage?.setItem(KEY, '1')
    else globalThis.sessionStorage?.removeItem(KEY)
  } catch {
    // Without storage (private mode): only the convenience is lost.
  }
}
