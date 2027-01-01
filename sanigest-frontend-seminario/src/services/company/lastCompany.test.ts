// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { forgetLastCompany, readCompanyInUseId, readLastCompanyId, selectCompany, shareCompanyOnFocus } from './lastCompany'

beforeEach(() => { sessionStorage.clear(); localStorage.clear() })
afterEach(() => vi.restoreAllMocks())

describe('lastCompany', () => {
  it('remembers the chosen company only in the tab and forgets it on logout', () => {
    selectCompany(vi.fn(), 7)
    expect(readLastCompanyId()).toBe(7)
    expect(localStorage.getItem('sanigest.lastCompanyId')).toBeNull()
    forgetLastCompany()
    expect(readLastCompanyId()).toBeNull()
  })

  it('the company in use is that of the tab in front, and logging out forgets it', () => {
    const focus = vi.spyOn(document, 'hasFocus').mockReturnValue(true)
    selectCompany(vi.fn(), 7)
    expect(readCompanyInUseId()).toBe(7)
    focus.mockReturnValue(false)
    selectCompany(vi.fn(), 8)
    expect(readCompanyInUseId()).toBe(7)
    shareCompanyOnFocus()
    window.dispatchEvent(new Event('focus'))
    expect(readCompanyInUseId()).toBe(8)
    forgetLastCompany()
    expect(readCompanyInUseId()).toBeNull()
  })
})
