/**
 * Devuelve un access token nuevo, o `null` si la sesión terminó. Lo registra la capa de Keycloak; así la capa de API
 * no depende de ella y los tests pueden simularla.
 */
export type RefreshHandler = () => Promise<string | null>

let handler: RefreshHandler | null = null

export function setRefreshHandler(fn: RefreshHandler | null): void {
  handler = fn
}

/** Sin handler configurado un 401 equivale a sesión terminada. Si el handler lanza, también. */
export async function refreshAccessToken(): Promise<string | null> {
  if (handler === null) {
    return null
  }
  try {
    return await handler()
  } catch {
    return null
  }
}
