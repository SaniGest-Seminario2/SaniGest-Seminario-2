import type { Dispatch } from '@reduxjs/toolkit'
import Keycloak from 'keycloak-js'
import { recordAccountAction, type AccountAction } from '@/features/auth/accountAction'
import { loggedOut, tokenReceived } from '@/features/auth/authSlice'
import { forgetLastCompany } from '@/features/company/lastCompany'
import { setInPlatform } from '@/features/platform/platformAccess'
import { setRefreshHandler } from '@/shared/api'
import { refreshSession } from '@/shared/api/baseQuery'
import { keycloakConfig } from '@/shared/config/env'
import { language } from '@/shared/i18n'

/**
 * The realm only registers `http://localhost:3000/` as a redirect URI and Keycloak rejects any other route
 * ("Parámetro no válido: redirect_uri"). That is why it always returns to the root: after the login the original
 * route is lost. It is not kept in storage to recover it, because on `/invitations/accept` it carries the
 * invitation token.
 * When the realm accepts `http://localhost:3000/*`, it will be possible to return to the current URL.
 */
const REDIRECT_URI = `${window.location.origin}/`

let keycloak: Keycloak | null = null
let initPromise: Promise<boolean> | null = null
let dispatchRef: Dispatch | null = null
let preparePromise: Promise<boolean> | null = null

/** Keycloak's screens, in the application's language and not in the browser's. */
const TO_KEYCLOAK = { redirectUri: REDIRECT_URI, locale: language } as const

/** Options common to every `init`; `initAuth` adds `onLoad`. */
const INIT_OPTIONS = { pkceMethod: 'S256', checkLoginIframe: false, ...TO_KEYCLOAK } as const

export type SignInMode = 'login' | 'register'

function instance(): Keycloak {
  keycloak ??= new Keycloak(keycloakConfig)
  return keycloak
}

/**
 * Initializes Keycloak only once (the promise is memoized: StrictMode mounts twice and a second `init` would try to
 * exchange the same authorization code). The tokens stay only in memory: in Redux and inside keycloak-js.
 */
export function initAuth(store: { dispatch: Dispatch }): Promise<boolean> {
  dispatchRef = store.dispatch
  initPromise ??= (async () => {
    const kc = instance()
    // Every refresh goes through here, and only baseQuery invokes this handler, with its mutex taken.
    setRefreshHandler(async () => {
      try {
        await kc.updateToken(-1)
        return kc.token ?? null
      } catch {
        return null
      }
    })
    // Proactive, but with the same mutex: calling updateToken directly here could overlap with a refresh caused by a 401.
    kc.onTokenExpired = () => {
      void refreshSession(store.dispatch)
    }
    kc.onActionUpdate = recordAccountAction
    // It returns to `/`: whoever opened an address of the platform panel goes back to it.
    if (globalThis.location?.pathname.startsWith('/platform')) setInPlatform(true)
    const authenticated = await kc.init({ ...INIT_OPTIONS, onLoad: 'login-required' })
    if (authenticated && kc.token) {
      store.dispatch(tokenReceived(kc.token))
    }
    return authenticated
  })()
  return initPromise
}

/**
 * Goes to Keycloak from a screen before the login (an invitation's), where `initAuth` has not run yet: that `init`
 * redirects immediately and would not let the user choose. keycloak-js only accepts one `init` per load, so it is
 * memoized; on return from Keycloak the page reloads and the normal startup uses `initAuth`.
 */
export async function signIn(mode: SignInMode): Promise<void> {
  const kc = instance()
  preparePromise ??= kc.init(INIT_OPTIONS).catch((error: unknown) => {
    // The failed instance accepts no other `init`: it is discarded so that the user can retry.
    keycloak = null
    preparePromise = null
    throw error
  })
  await preparePromise
  await (mode === 'register' ? kc.register(TO_KEYCLOAK) : kc.login(TO_KEYCLOAK))
}

/** New login after the session expired. The user triggers it, so as not to lose what they were typing. */
export function login(): Promise<void> {
  forgetLastCompany()
  return instance().login(TO_KEYCLOAK)
}

/**
 * Asks for the password and the code again even though the session is still open: the platform panel requires that
 * this session has gone through the code.
 */
export function loginWithCode(): Promise<void> {
  return instance().login({ prompt: 'login', ...TO_KEYCLOAK })
}

/** Opens Keycloak's screen to change the name or the password. It keeps the company: it returns to the profile. */
export function startAccountAction(action: AccountAction): Promise<void> {
  return instance().login({ action, ...TO_KEYCLOAK })
}

export function logout(): Promise<void> {
  forgetLastCompany()
  setInPlatform(false)
  dispatchRef?.(loggedOut())
  return instance().logout({ redirectUri: REDIRECT_URI })
}
