/**
 * Resultado de una acción de cuenta hecha en Keycloak (cambiar el nombre). Keycloak siempre vuelve a `/`, así
 * que el arranque lo usa para regresar al perfil, donde se muestra. Solo en memoria: al recargar se olvida.
 */
export type AccountAction = 'UPDATE_PROFILE'
export type AccountActionResult = { action: AccountAction; status: 'success' | 'cancelled' | 'error' }

let result: AccountActionResult | null = null

/** `action` llega de la URL: una desconocida se ignora. */
export function recordAccountAction(status: AccountActionResult['status'], action: string | undefined): void {
  if (action === 'UPDATE_PROFILE') result = { action, status }
}

export const peekAccountAction = (): AccountActionResult | null => result

export function clearAccountAction(): void {
  result = null
}
