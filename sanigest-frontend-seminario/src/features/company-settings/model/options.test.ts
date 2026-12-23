import { describe, expect, it } from 'vitest'
import { creditTermOptions } from './options'

describe('creditTermOptions', () => {
  it('ofrece los plazos habituales y conserva uno guardado fuera de la lista', () => {
    expect(creditTermOptions(30).map((o) => o.value)).toEqual(['15', '30', '45', '60', '90'])
    expect(creditTermOptions(20).map((o) => o.value)).toEqual(['15', '20', '30', '45', '60', '90'])
    expect(creditTermOptions(null).map((o) => o.value)).toEqual(['15', '30', '45', '60', '90'])
  })
})
