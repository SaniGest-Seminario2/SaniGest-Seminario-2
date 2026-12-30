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
 * El realm solo registra `http://localhost:3000/` como redirect URI y Keycloak rechaza cualquier otra ruta
 * ("Parámetro no válido: redirect_uri"). Por eso siempre se vuelve a la raíz: tras el login se pierde la ruta
 * original. No se guarda en storage para recuperarla, porque en `/invitations/accept` lleva el token de invitación.
 * Cuando el realm acepte `http://localhost:3000/*`, se puede volver a la URL actual.
 */
const REDIRECT_URI = `${window.location.origin}/`

let keycloak: Keycloak | null = null
let initPromise: Promise<boolean> | null = null
let dispatchRef: Dispatch | null = null
let preparePromise: Promise<boolean> | null = null

/** Las pantallas de Keycloak, en el idioma de la aplicación y no en el del navegador. */
const TO_KEYCLOAK = { redirectUri: REDIRECT_URI, locale: language } as const

/** Opciones comunes a todo `init`; `initAuth` agrega `onLoad`. */
const INIT_OPTIONS = { pkceMethod: 'S256', checkLoginIframe: false, ...TO_KEYCLOAK } as const

export type SignInMode = 'login' | 'register'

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
    kc.onActionUpdate = recordAccountAction
    // Se vuelve a `/`: quien abrió una dirección del panel de plataforma regresa a él.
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
 * Va a Keycloak desde una pantalla previa al login (la de una invitación), donde `initAuth` aún no corrió: ese `init`
 * redirige de inmediato y no dejaría elegir. keycloak-js solo admite un `init` por carga, así que se memoriza; al volver
 * de Keycloak la página se recarga y el arranque normal usa `initAuth`.
 */
export async function signIn(mode: SignInMode): Promise<void> {
  const kc = instance()
  preparePromise ??= kc.init(INIT_OPTIONS).catch((error: unknown) => {
    // La instancia fallida no admite otro `init`: se descarta para que el usuario pueda reintentar.
    keycloak = null
    preparePromise = null
    throw error
  })
  await preparePromise
  await (mode === 'register' ? kc.register(TO_KEYCLOAK) : kc.login(TO_KEYCLOAK))
}

/** Nuevo login tras expirar la sesión. Lo dispara el usuario, para no perder lo que estaba escribiendo. */
export function login(): Promise<void> {
  forgetLastCompany()
  return instance().login(TO_KEYCLOAK)
}

/**
 * Vuelve a pedir contraseña y código aunque la sesión siga abierta: el panel de plataforma exige que esta sesión haya
 * pasado por el código.
 */
export function loginWithCode(): Promise<void> {
  return instance().login({ prompt: 'login', ...TO_KEYCLOAK })
}

/** Abre la pantalla de Keycloak para cambiar el nombre o la contraseña. Conserva la empresa: se vuelve al perfil. */
export function startAccountAction(action: AccountAction): Promise<void> {
  return instance().login({ action, ...TO_KEYCLOAK })
}

export function logout(): Promise<void> {
  forgetLastCompany()
  setInPlatform(false)
  dispatchRef?.(loggedOut())
  return instance().logout({ redirectUri: REDIRECT_URI })
}
