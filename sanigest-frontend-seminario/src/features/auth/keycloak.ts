import type { Dispatch } from '@reduxjs/toolkit'
import Keycloak from 'keycloak-js'
import { loggedOut, tokenReceived } from '@/features/auth/authSlice'
import { setRefreshHandler } from '@/shared/api'
import { refreshSession } from '@/shared/api/baseQuery'
import { keycloakConfig } from '@/shared/config/env'

/**
 * El realm solo registra `http://localhost:3000/` como redirect URI y Keycloak rechaza cualquier otra ruta
 * ("Parámetro no válido: redirect_uri"). Por eso siempre se vuelve a la raíz: tras el login se pierde la ruta
 * original. No se guarda en storage para recuperarla, porque en `/invitations/accept` lleva el token de invitación.
 * Cuando el realm acepte `http://localhost:3000/*`, se puede volver a la URL actual.
 */
const REDIRECT_URI = `${window.location.origin}/`

let keycloak: Keycloak | null = null
let initPromise: Promise<boolean> | null = null
let dispatchRef: Dispatch | null = null

function instance(): Keycloak {
  keycloak ??= new Keycloak(keycloakConfig)
  return keycloak
}

/**
 * Inicializa Keycloak una sola vez (la promesa se memoriza: StrictMode monta dos veces y un segundo `init` intentaría
 * canjear el mismo código de autorización). Los tokens quedan solo en memoria: en Redux y dentro de keycloak-js.
 */
export function initAuth(store: { dispatch: Dispatch }): Promise<boolean> {
  dispatchRef = store.dispatch
  initPromise ??= (async () => {
    const kc = instance()
    // Todo refresh pasa por aquí, y este handler solo lo invoca baseQuery con su mutex tomado.
    setRefreshHandler(async () => {
      try {
        await kc.updateToken(-1)
        return kc.token ?? null
      } catch {
        return null
      }
    })
    // Proactivo, pero con el mismo mutex: llamar a updateToken aquí directamente podría solaparse con un refresh por 401.
    kc.onTokenExpired = () => {
      void refreshSession(store.dispatch)
    }
    const authenticated = await kc.init({
      onLoad: 'login-required',
      pkceMethod: 'S256',
      checkLoginIframe: false,
      redirectUri: REDIRECT_URI,
    })
    if (authenticated && kc.token) {
      store.dispatch(tokenReceived(kc.token))
    }
    return authenticated
  })()
  return initPromise
}

/** Nuevo login tras expirar la sesión. Lo dispara el usuario, para no perder lo que estaba escribiendo. */
export function login(): Promise<void> {
  return instance().login({ redirectUri: REDIRECT_URI })
}

export function logout(): Promise<void> {
  dispatchRef?.(loggedOut())
  return instance().logout({ redirectUri: REDIRECT_URI })
}
