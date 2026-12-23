import { describe, expect, it } from 'vitest'
import { COUNTRY_NAMES, countryOptions, DEFAULT_COUNTRY } from './countries'

describe('countries', () => {
  it('República Dominicana va primero y los nombres están en español, sin repetir', () => {
    expect(COUNTRY_NAMES[0]).toBe(DEFAULT_COUNTRY)
    expect(COUNTRY_NAMES).toContain('Estados Unidos')
    expect(COUNTRY_NAMES).toContain('Haití')
    expect(new Set(COUNTRY_NAMES).size).toBe(COUNTRY_NAMES.length)
  })

  it('conserva un valor guardado fuera de la lista', () => {
    const values = countryOptions('Rep. Dom.', 'Sin especificar').map((o) => o.value)
    expect(values.slice(0, 3)).toEqual(['', 'Rep. Dom.', DEFAULT_COUNTRY])
    expect(countryOptions(DEFAULT_COUNTRY).filter((o) => o.value === DEFAULT_COUNTRY)).toHaveLength(1)
  })
})
