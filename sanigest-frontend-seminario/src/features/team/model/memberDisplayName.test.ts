import { describe, expect, it } from 'vitest'
import { memberDisplayName } from './memberDisplayName'

const USER = '3f1c2a4e-8b7d-4c6a-9e5f-1a2b3c4d5e6f'

describe('memberDisplayName', () => {
  it('sin datos: "Miembro · " y los 8 primeros caracteres, con el UUID en el title', () => {
    expect(memberDisplayName({ userId: USER }, 'otro')).toEqual({ name: 'Miembro · 3f1c2a4e', secondary: null, title: USER })
  })

  it('el usuario actual sin datos es "Tú"', () => {
    expect(memberDisplayName({ userId: USER }, USER)).toEqual({ name: 'Tú', secondary: null, title: USER })
  })

  it('con nombre y correo los usa', () => {
    expect(memberDisplayName({ userId: USER, firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' }, 'otro'))
      .toEqual({ name: 'Ana Pérez', secondary: 'ana@example.com', title: null })
  })

  it('con datos y siendo el usuario actual lo marca', () => {
    expect(memberDisplayName({ userId: USER, firstName: 'Ana', lastName: null, email: null }, USER).name).toBe('Ana (tú)')
  })

  it('solo con correo usa el correo; nulos o en blanco cuentan como ausentes', () => {
    expect(memberDisplayName({ userId: USER, firstName: '  ', lastName: null, email: 'x@y.do' }, null).name).toBe('x@y.do')
    expect(memberDisplayName({ userId: USER, firstName: null, lastName: null, email: null }, undefined).name).toBe('Miembro · 3f1c2a4e')
  })
})
