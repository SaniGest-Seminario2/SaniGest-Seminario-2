// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest'
import { captureReturnPath, forgetReturnPath, readReturnPath, RETURN_PATH_TTL_MS } from './returnPath'

const INVITATION = '/invitations/accept'
const openAt = (address: string) => window.history.replaceState(null, '', address)
const store = (value: unknown) => sessionStorage.setItem('sanigest.returnPath', JSON.stringify(value))

beforeEach(() => sessionStorage.clear())

describe('returnPath', () => {
  it('keeps the address with its filters until it is forgotten', () => {
    openAt('/invoices?status=ISSUED')
    captureReturnPath(INVITATION)
    openAt('/')
    captureReturnPath(INVITATION)
    expect(readReturnPath()).toBe('/invoices?status=ISSUED')
    forgetReturnPath()
    expect(readReturnPath()).toBeNull()
  })

  it('does not keep an invitation, whose link carries a token', () => {
    openAt(`${INVITATION}?token=secret`)
    captureReturnPath(INVITATION)
    expect(sessionStorage.length).toBe(0)
  })

  it('expires', () => {
    openAt('/invoices')
    captureReturnPath(INVITATION, 1000)
    expect(readReturnPath(1000 + RETURN_PATH_TTL_MS)).toBe('/invoices')
    expect(readReturnPath(1001 + RETURN_PATH_TTL_MS)).toBeNull()
  })

  it.each(['//other.site', '/\\other.site', 'https://other.site', 7, undefined])('ignores %s, which is not a path of the application', (path) => {
    store({ path, savedAt: Date.now() })
    expect(readReturnPath()).toBeNull()
  })
})
