/**
 * Invitación que sobrevive al login.
 *
 * El realm solo acepta `http://localhost:3000/` como redirect, así que al volver de Keycloak se pierde
 * `/invitations/accept#invitationId=…&token=…`. Antes de iniciar Keycloak se guarda la invitación en sessionStorage
 * y se borran el fragmento y el query de la URL (así el token tampoco viaja a Keycloak dentro del redirect_uri ni
 * queda en el historial).
 *
 * Es la única excepción a "nada en storage": el token de invitación es de un solo uso, se guarda por pestaña
 * (sessionStorage), vence a los 10 minutos y se borra al leerlo. Los tokens de Keycloak siguen solo en memoria.
 * Nunca registrar el token en logs.
 */

/** Sin `token` cuando se acepta desde "mis invitaciones": autoriza el correo verificado. Con enlace siempre lo lleva. */
export type PendingInvitation = { invitationId: string; token?: string }

const KEY = 'sanigest.pendingInvitation'
export const ACCEPT_PATH = '/invitations/accept'
export const PENDING_INVITATION_TTL_MS = 10 * 60 * 1000

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const TOKEN = /^[A-Za-z0-9_-]{43}$/

type Stored = Required<PendingInvitation> & { savedAt: number }

function storage(): Storage | null {
  try {
    return globalThis.sessionStorage ?? null
  } catch {
    return null
  }
}

function isValid(invitationId: unknown, token: unknown): boolean {
  return typeof invitationId === 'string' && UUID.test(invitationId) && typeof token === 'string' && TOKEN.test(token)
}

/**
 * Los datos del enlace van en el fragmento (`#invitationId=…&token=…`, formato de `InvitationLinkBuilder` en
 * notification-service): el navegador no lo envía al servidor y el token no queda en sus logs. También se acepta el
 * query, por si el enlace viene en ese formato.
 */
function linkParams({ hash, search }: { hash: string; search: string }): URLSearchParams {
  const fragment = new URLSearchParams(hash.replace(/^#/, ''))
  return fragment.has('invitationId') || fragment.has('token') ? fragment : new URLSearchParams(search)
}

/**
 * Enlace del correo pegado por el usuario (`…/invitations/accept#invitationId=…&token=…`), con las mismas reglas de
 * forma que la captura. Se acepta cualquier origen: el enlace puede venir de otro entorno (local, producción).
 */
export function parseInvitationLink(text: string): PendingInvitation | null {
  let url: URL
  try {
    url = new URL(text.trim())
  } catch {
    return null
  }
  if (url.pathname.replace(/\/+$/, '') !== ACCEPT_PATH) return null
  const params = linkParams(url)
  const invitationId = params.get('invitationId')
  const token = params.get('token')
  return isValid(invitationId, token) ? { invitationId: invitationId as string, token: token as string } : null
}

/**
 * Para leer la invitación del state de navegación, que el historial del navegador puede devolver con cualquier forma. El
 * token puede faltar, pero si está debe ser válido.
 */
export function asPendingInvitation(value: unknown): PendingInvitation | null {
  if (typeof value !== 'object' || value === null) return null
  const { invitationId, token } = value as Record<string, unknown>
  if (token === undefined && typeof invitationId === 'string' && UUID.test(invitationId)) return { invitationId }
  return isValid(invitationId, token) ? { invitationId: invitationId as string, token: token as string } : null
}

/**
 * Se llama en `main.tsx` antes de `initAuth`. Solo actúa en `/invitations/accept`; con una forma inválida no guarda
 * nada (la página dirá que el enlace no es válido), pero igual limpia la URL.
 */
export function capturePendingInvitation(now: number = Date.now()): void {
  const { pathname, search, hash } = window.location
  if (pathname !== ACCEPT_PATH || (search === '' && hash === '')) {
    return
  }
  const params = linkParams({ hash, search })
  const invitationId = params.get('invitationId')
  const token = params.get('token')
  if (isValid(invitationId, token)) {
    const value: Stored = { invitationId: invitationId as string, token: token as string, savedAt: now }
    try {
      storage()?.setItem(KEY, JSON.stringify(value))
    } catch {
      // Sin storage la invitación no sobrevive al login; la página mostrará el enlace como no válido.
    }
  }
  window.history.replaceState(window.history.state, '', pathname)
}

function read(now: number): PendingInvitation | null {
  const raw = storage()?.getItem(KEY)
  if (!raw) return null
  try {
    const value: unknown = JSON.parse(raw)
    if (typeof value !== 'object' || value === null) return null
    const { invitationId, token, savedAt } = value as Record<string, unknown>
    if (!isValid(invitationId, token) || typeof savedAt !== 'number') return null
    if (now - savedAt > PENDING_INVITATION_TTL_MS || now < savedAt) return null
    return { invitationId: invitationId as string, token: token as string }
  } catch {
    return null
  }
}

/** Para el arranque: saber si hay que ir a aceptar, sin consumirla. */
export function hasPendingInvitation(now: number = Date.now()): boolean {
  return read(now) !== null
}

/** Lee y **borra siempre**: la invitación solo se puede tomar una vez. Vencida o dañada → null. */
export function takePendingInvitation(now: number = Date.now()): PendingInvitation | null {
  const value = read(now)
  try {
    storage()?.removeItem(KEY)
  } catch {
    // Nada que limpiar.
  }
  return value
}
