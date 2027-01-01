/**
 * Invitation that survives the login.
 *
 * The realm only accepts `http://localhost:3000/` as a redirect, so `/invitations/accept#invitationId=…&token=…` is
 * lost on return from Keycloak. Before starting Keycloak the invitation is kept in sessionStorage and the URL's
 * fragment and query are removed (that way the token neither travels to Keycloak inside the redirect_uri nor stays
 * in the history).
 *
 * It is the only exception to "nothing in storage": the invitation token is single-use, is kept per tab
 * (sessionStorage), expires after 10 minutes and is deleted when read. Keycloak's tokens still live only in memory.
 * Never log the token.
 */

/** Without `token` when accepting from "mis invitaciones": the verified email authorizes. With a link it always carries it. */
export type PendingInvitation = { invitationId: string; token?: string }

const KEY = 'sanigest.pendingInvitation'
export const ACCEPT_PATH = '/invitations/accept'
export const PENDING_INVITATION_TTL_MS = 10 * 60 * 1000

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const TOKEN = /^[A-Za-z0-9_-]{43}$/

type StoredInvitation = Required<PendingInvitation> & { savedAt: number }

function getSessionStorage(): Storage | null {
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
 * The link's data goes in the fragment (`#invitationId=…&token=…`, the format of notification-service's
 * `InvitationLinkBuilder`): the browser does not send it to the server and the token does not stay in its logs. The
 * query is also accepted, in case the link comes in that format.
 */
function linkParams({ hash, search }: { hash: string; search: string }): URLSearchParams {
  const fragment = new URLSearchParams(hash.replace(/^#/, ''))
  return fragment.has('invitationId') || fragment.has('token') ? fragment : new URLSearchParams(search)
}

/**
 * Email link pasted by the user (`…/invitations/accept#invitationId=…&token=…`), with the same form rules as the
 * capture. Any origin is accepted: the link may come from another environment (local, production).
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
 * To read the invitation from the navigation state, which the browser's history may return in any form. The token may be
 * missing, but if it is there it must be valid.
 */
export function asPendingInvitation(value: unknown): PendingInvitation | null {
  if (typeof value !== 'object' || value === null) return null
  const { invitationId, token } = value as Record<string, unknown>
  if (token === undefined && typeof invitationId === 'string' && UUID.test(invitationId)) return { invitationId }
  return isValid(invitationId, token) ? { invitationId: invitationId as string, token: token as string } : null
}

/**
 * It is called in `main.tsx` before `initAuth`. It only acts on `/invitations/accept`; with an invalid form it
 * stores nothing (the page will say that the link is not valid), but it cleans the URL anyway.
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
    const value: StoredInvitation = { invitationId: invitationId as string, token: token as string, savedAt: now }
    try {
      getSessionStorage()?.setItem(KEY, JSON.stringify(value))
    } catch {
      // Without storage the invitation does not survive the login; the page will show the link as not valid.
    }
  }
  window.history.replaceState(window.history.state, '', pathname)
}

function readStored(now: number): PendingInvitation | null {
  const raw = getSessionStorage()?.getItem(KEY)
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

/** For startup: knowing whether to go and accept, without consuming it. */
export function hasPendingInvitation(now: number = Date.now()): boolean {
  return readStored(now) !== null
}

/** Reads and **always deletes**: the invitation can only be taken once. Expired or damaged → null. */
export function takePendingInvitation(now: number = Date.now()): PendingInvitation | null {
  const value = readStored(now)
  try {
    getSessionStorage()?.removeItem(KEY)
  } catch {
    // Nothing to clean.
  }
  return value
}
