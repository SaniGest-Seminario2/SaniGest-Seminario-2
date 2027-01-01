import type { Dispatch } from '@reduxjs/toolkit'
import { companySelected } from '@/store/slices/activeCompanySlice'

/**
 * Company open in this tab, so that reloading does not leave it (Keycloak always returns to `/`). It lives in sessionStorage and is forgotten
 * on logout: each login starts on the welcome page. It is only an id (not a secret); even so it is validated against the active memberships
 * before using it, because the access may have been lost since the last visit.
 */
const KEY = 'sanigest.lastCompanyId'

/**
 * Company of the tab being used, in localStorage: a link opened in another tab belongs to the company of the tab where it was clicked, and
 * the new one has no company of its own. Only for that: opening the application without a link still asks for the company.
 */
const SHARED_KEY = 'sanigest.companyInUseId'

export const readLastCompanyId = (): number | null => readCompanyId(() => globalThis.sessionStorage, KEY)

export const readCompanyInUseId = (): number | null => readCompanyId(() => globalThis.localStorage, SHARED_KEY)

/** The storage is asked for inside the `try`: with cookies blocked, reading the property already throws. */
function readCompanyId(storage: () => Storage | undefined, key: string): number | null {
  try {
    const raw = storage()?.getItem(key)
    if (raw === null || raw === undefined) return null
    const id = Number(raw)
    return Number.isInteger(id) && id > 0 ? id : null
  } catch {
    return null
  }
}

function rememberCompanyId(id: number): void {
  try {
    globalThis.sessionStorage?.setItem(KEY, String(id))
  } catch {
    // Without storage (private mode, quota): only the convenience is lost.
  }
  // A tab opened in the background does not replace the company of the one in front.
  if (document.hasFocus()) shareCompanyInUse()
}

function shareCompanyInUse(): void {
  const id = readLastCompanyId()
  if (id === null) return
  try {
    globalThis.localStorage?.setItem(SHARED_KEY, String(id))
  } catch {
    // Without storage, a link in another tab asks for the company.
  }
}

/** With tabs of different companies, the one in use is that of the last one the person went to. It is called in `main.tsx`. */
export function shareCompanyOnFocus(): void {
  window.addEventListener('focus', shareCompanyInUse)
}

/** On logout or on logging in again: the next startup shows the welcome page. */
export function forgetLastCompany(): void {
  try {
    globalThis.sessionStorage?.removeItem(KEY)
    globalThis.localStorage?.removeItem(SHARED_KEY)
  } catch {
    // Without storage there was nothing remembered.
  }
}

/** Activates the company and remembers it. The id's validation is in the `prepare` of `companySelected`. */
export function selectCompany(dispatch: Dispatch, id: number): void {
  dispatch(companySelected(id))
  rememberCompanyId(id)
}
