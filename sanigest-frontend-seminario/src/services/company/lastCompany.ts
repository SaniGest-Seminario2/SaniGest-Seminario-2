import type { Dispatch } from '@reduxjs/toolkit'
import { companySelected } from '@/store/slices/activeCompanySlice'

/**
 * Company open in this tab, so that reloading does not leave it (Keycloak always returns to `/`). It lives in sessionStorage and is forgotten
 * on logout: each login starts on the welcome page. It is only an id (not a secret); even so it is validated against the active memberships
 * before using it, because the access may have been lost since the last visit.
 */
const KEY = 'sanigest.lastCompanyId'

export function readLastCompanyId(): number | null {
  try {
    const raw = globalThis.sessionStorage?.getItem(KEY)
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
}

/** On logout or on logging in again: the next startup shows the welcome page. */
export function forgetLastCompany(): void {
  try {
    globalThis.sessionStorage?.removeItem(KEY)
  } catch {
    // Without storage there was nothing remembered.
  }
}

/** Activates the company and remembers it. The id's validation is in the `prepare` of `companySelected`. */
export function selectCompany(dispatch: Dispatch, id: number): void {
  dispatch(companySelected(id))
  rememberCompanyId(id)
}
