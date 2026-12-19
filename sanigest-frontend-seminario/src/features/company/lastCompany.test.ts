// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { forgetLastCompany, readLastCompanyId, selectCompany } from './lastCompany'

beforeEach(() => sessionStorage.clear())

describe('lastCompany', () => {
  it('recuerda la empresa elegida solo en la pestaña y la olvida al cerrar sesión', () => {
    selectCompany(vi.fn(), 7)
    expect(readLastCompanyId()).toBe(7)
    expect(localStorage.getItem('sanigest.lastCompanyId')).toBeNull()
    forgetLastCompany()
    expect(readLastCompanyId()).toBeNull()
  })
})
