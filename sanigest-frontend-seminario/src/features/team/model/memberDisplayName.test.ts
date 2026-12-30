import { describe, expect, it } from 'vitest'
import { memberDisplayName } from './memberDisplayName'

const USER = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'

describe('memberDisplayName', () => {
  it('without data: "Miembro · " and the first 8 characters, with the UUID in the title', () => {
    expect(memberDisplayName({ userId: USER }, 'otro')).toEqual({ name: 'Miembro · 3f1c2a4e', secondary: null, title: USER })
  })

  it('the current user without data is "Tú"', () => {
    expect(memberDisplayName({ userId: USER }, USER)).toEqual({ name: 'Tú', secondary: null, title: USER })
  })

  it('with name and email it uses them', () => {
    expect(memberDisplayName({ userId: USER, firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' }, 'otro'))
      .toEqual({ name: 'Ana Pérez', secondary: 'ana@example.com', title: null })
  })

  it('with data and being the current user it marks it', () => {
    expect(memberDisplayName({ userId: USER, firstName: 'Ana', lastName: null, email: null }, USER).name).toBe('Ana (tú)')
  })

  it('with only an email it uses the email; null or blank values count as missing', () => {
    expect(memberDisplayName({ userId: USER, firstName: '  ', lastName: null, email: 'x@y.do' }, null).name).toBe('x@y.do')
    expect(memberDisplayName({ userId: USER, firstName: null, lastName: null, email: null }, undefined).name).toBe('Miembro · 3f1c2a4e')
  })
})
