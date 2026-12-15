// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest'
import {
  capturePendingInvitation, hasPendingInvitation, PENDING_INVITATION_TTL_MS, takePendingInvitation,
} from './pendingInvitation'

const ID = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'
const TOKEN = 'A'.repeat(40) + '_-9'

function visit(url: string) {
  window.history.replaceState(null, '', url)
}

beforeEach(() => {
  sessionStorage.clear()
  visit('/')
})

describe('pendingInvitation', () => {
  it('captura la invitación y limpia el query de la URL', () => {
    visit(`/invitations/accept?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    expect(window.location.pathname).toBe('/invitations/accept')
    expect(window.location.search).toBe('')
    expect(hasPendingInvitation()).toBe(true)
    expect(takePendingInvitation()).toEqual({ invitationId: ID, token: TOKEN })
  })

  it('take borra: la segunda lectura es null', () => {
    visit(`/invitations/accept?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    takePendingInvitation()
    expect(takePendingInvitation()).toBeNull()
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
  })

  it('vencida devuelve null y también se borra', () => {
    visit(`/invitations/accept?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation(1_000)
    expect(takePendingInvitation(1_000 + PENDING_INVITATION_TTL_MS + 1)).toBeNull()
    expect(sessionStorage.getItem('sanigest.pendingInvitation')).toBeNull()
  })

  it.each([
    ['UUID en mayúsculas', `invitationId=${ID.toUpperCase()}&token=${TOKEN}`],
    ['UUID inválido', `invitationId=abc&token=${TOKEN}`],
    ['token corto', `invitationId=${ID}&token=abc`],
    ['token con caracteres inválidos', `invitationId=${ID}&token=${'A'.repeat(42)}=`],
    ['sin token', `invitationId=${ID}`],
  ])('con %s no guarda nada pero limpia la URL', (_name, query) => {
    visit(`/invitations/accept?${query}`)
    capturePendingInvitation()
    expect(sessionStorage.length).toBe(0)
    expect(window.location.search).toBe('')
  })

  it('no actúa fuera de /invitations/accept', () => {
    visit(`/team?invitationId=${ID}&token=${TOKEN}`)
    capturePendingInvitation()
    expect(sessionStorage.length).toBe(0)
    expect(window.location.search).not.toBe('')
  })
})
