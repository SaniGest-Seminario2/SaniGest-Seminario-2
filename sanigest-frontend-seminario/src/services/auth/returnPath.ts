/**
 * Address the application was opened with, so that a link opened in another tab, or a reload, ends where it points: Keycloak always
 * returns to `/`. It lives in this tab's sessionStorage until the application gets there, and expires so that an abandoned login does
 * not decide where a later one starts.
 */
const KEY = 'sanigest.returnPath'
export const RETURN_PATH_TTL_MS = 10 * 60 * 1000

/** A path of this application: `//other.site` would be another one. */
const isOwnPath = (path: unknown): path is string => typeof path === 'string' && /^\/(?![/\\])/.test(path)

/**
 * It is called in `main.tsx` before Keycloak starts. `/` is not an address to go back to, and neither is `invitationPath`: its link carries
 * a token, so `pendingInvitation.ts` keeps it.
 */
export function captureReturnPath(invitationPath: string, now: number = Date.now()): void {
  const { pathname, search } = window.location
  if (pathname === '/' || pathname === invitationPath) return
  try {
    sessionStorage.setItem(KEY, JSON.stringify({ path: pathname + search, savedAt: now }))
  } catch {
    // Without storage the application starts on its home, as if `/` had been opened.
  }
}

export function readReturnPath(now: number = Date.now()): string | null {
  try {
    const { path, savedAt } = JSON.parse(sessionStorage.getItem(KEY) ?? '{}') as Record<string, unknown>
    if (!isOwnPath(path) || typeof savedAt !== 'number') return null
    return now >= savedAt && now - savedAt <= RETURN_PATH_TTL_MS ? path : null
  } catch {
    return null
  }
}

export function forgetReturnPath(): void {
  try {
    sessionStorage.removeItem(KEY)
  } catch {
    // Without storage there was nothing to forget.
  }
}
