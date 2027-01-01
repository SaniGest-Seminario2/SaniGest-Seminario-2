/**
 * Returns a new access token, or `null` if the session ended. The Keycloak layer registers it; that way the API
 * layer does not depend on it and the tests can simulate it.
 */
export type RefreshHandler = () => Promise<string | null>

let handler: RefreshHandler | null = null

export function setRefreshHandler(refreshHandler: RefreshHandler | null): void {
  handler = refreshHandler
}

/** Without a configured handler a 401 is the same as an ended session. If the handler throws, too. */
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
