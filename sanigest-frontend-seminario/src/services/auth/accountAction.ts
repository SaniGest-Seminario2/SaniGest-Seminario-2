/**
 * Result of an account action done in Keycloak (changing the name). Keycloak always returns to `/`, so
 * startup uses it to go back to the profile, where it is shown. Only in memory: it is forgotten on reload.
 */
export type AccountAction = 'UPDATE_PROFILE'
export type AccountActionResult = { action: AccountAction; status: 'success' | 'cancelled' | 'error' }

let result: AccountActionResult | null = null

/** `action` comes from the URL: an unknown one is ignored. */
export function recordAccountAction(status: AccountActionResult['status'], action: string | undefined): void {
  if (action === 'UPDATE_PROFILE') result = { action, status }
}

export const peekAccountAction = (): AccountActionResult | null => result

export function clearAccountAction(): void {
  result = null
}
