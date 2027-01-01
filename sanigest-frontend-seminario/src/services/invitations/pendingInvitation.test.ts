// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest'
import {
  capturePendingInvitation, hasPendingInvitation, parseInvitationLink, PENDING_INVITATION_TTL_MS, takePendingInvitation,
} from './pendingInvitation'

const ID = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'
const TOKEN = 'A'.repeat(40) + '_-9'

function visitUrl(url: string) {
  window.history.replaceState(null, '', url)
}

beforeEach(() => {
  sessionStorage.clear()
  visitUrl('/')
})

describe('pendingInvitation', () => {
  it('captures the invitation from the fragment, as it comes in the email, and cleans the URL', () => {
    visitUrl(`/invitations/accept#invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    expect(window.location.pathname).toBe('/invitations/accept')
    expect(window.location.hash).toBe('')
    expect(takePendingInvitation()).toEqual({ invitationId: ID, token: TOKEN })
  })

  it('an invalid fragment stores nothing but is removed from the URL', () => {
    visitUrl(`/invitations/accept#invitationId=${ID}&token=abc`)
    capturePendingInvitation()
    expect(sessionStorage.length).toBe(0)
    expect(window.location.hash).toBe('')
  })

  it('a pasted link is read from the fragment or the query', () => {
    const expected = { invitationId: ID, token: TOKEN }
    expect(parseInvitationLink(`http://localhost:3000/invitations/accept#invitationId=${ID}&token=${TOKEN}`)).toEqual(expected)
    expect(parseInvitationLink(`http://localhost:3000/invitations/accept?invitationId=${ID}&token=${TOKEN}`)).toEqual(expected)
  })

  it('captures the invitation and cleans the query from the URL', () => {
    visitUrl(`/invitations/accept?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    expect(window.location.pathname).toBe('/invitations/accept')
    expect(window.location.search).toBe('')
    expect(hasPendingInvitation()).toBe(true)
    expect(takePendingInvitation()).toEqual({ invitationId: ID, token: TOKEN })
  })

  it('take deletes: the second read is null', () => {
    visitUrl(`/invitations/accept?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    takePendingInvitation()
    expect(takePendingInvitation()).toBeNull()
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
  })

  it('expired returns null and is also deleted', () => {
    visitUrl(`/invitations/accept?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation(1_000)
    expect(takePendingInvitation(1_000 + PENDING_INVITATION_TTL_MS + 1)).toBeNull()
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
  })

  it.each([
    ['an uppercase UUID', `invitationId=${ID.toUpperCase()}&token=${TOKEN}`],
    ['an invalid UUID', `invitationId=abc&token=${TOKEN}`],
    ['a short token', `invitationId=${ID}&token=abc`],
    ['a token with invalid characters', `invitationId=${ID}&token=${'A'.repeat(42)}=`],
    ['no token', `invitationId=${ID}`],
  ])('with %s it stores nothing but cleans the URL', (_name, query) => {
    visitUrl(`/invitations/accept?${query}`)
    capturePendingInvitation()
    expect(sessionStorage.length).toBe(0)
    expect(window.location.search).toBe('')
  })

  it('does nothing outside /invitations/accept', () => {
    visitUrl(`/team?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    expect(sessionStorage.length).toBe(0)
    expect(window.location.search).not.toBe('')
  })
})
