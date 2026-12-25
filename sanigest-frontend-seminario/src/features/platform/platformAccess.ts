import { useAppSelector } from '@/app/hooks'
import { selectAccessToken, type AuthState } from '@/features/auth/authSlice'

/**
 * Acceso al panel de plataforma, solo para los dueños de SaniGest. Se lee del token para decidir qué se muestra; quien
 * autoriza es el backend (docs/platform-panel.md), con las mismas dos condiciones.
 * - `code-required`: tiene el rol, pero esta sesión no pasó por el código de verificación.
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
 * La pestaña está en el panel. Keycloak siempre vuelve a `/`: con esto, recargar o iniciar sesión de nuevo regresa al
 * panel y no a la bienvenida.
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
    // Sin storage (modo privado): solo se pierde la comodidad.
  }
}
