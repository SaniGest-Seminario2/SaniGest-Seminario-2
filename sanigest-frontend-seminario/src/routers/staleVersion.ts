const KEY = 'sanigest.reloadedAt'
const AGAIN_AFTER_MS = 60_000

/**
 * After a deployment, a tab that was already open asks for files that no longer exist. It is reloaded to get the new version, once:
 * if it fails again, the error screen is shown.
 */
export function reloadOnStaleVersion(reload: () => void = () => window.location.reload()): void {
  window.addEventListener('vite:preloadError', () => {
    if (!navigator.onLine) return
    const last = Number(sessionStorage.getItem(KEY) ?? 0)
    if (Date.now() - last < AGAIN_AFTER_MS) return
    sessionStorage.setItem(KEY, String(Date.now()))
    reload()
  })
}
