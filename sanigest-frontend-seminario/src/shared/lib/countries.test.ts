import { describe, expect, it } from 'vitest'
import { COUNTRY_OPTIONS, countryCode, DEFAULT_COUNTRY, isCountry } from './countries'

describe('countries', () => {
  it('offers each code once by its name, with República Dominicana first and the rest sorted', () => {
    expect(COUNTRY_OPTIONS[0]).toEqual({ value: DEFAULT_COUNTRY, label: 'República Dominicana' })
    expect(COUNTRY_OPTIONS).toContainEqual({ value: 'US', label: 'Estados Unidos' })
    expect(COUNTRY_OPTIONS[1].label).toBe('Afganistán')
    expect(new Set(COUNTRY_OPTIONS.map((option) => option.value)).size).toBe(COUNTRY_OPTIONS.length)
    expect(new Set(COUNTRY_OPTIONS.map((option) => option.label)).size).toBe(COUNTRY_OPTIONS.length)
  })

  it('recognizes a country by its name in either language or its code', () => {
    expect(['Haití', 'haiti', 'United States', 'Estados Unidos', 'us'].map(countryCode)).toEqual(['HT', 'HT', 'US', 'US', 'US'])
    expect(countryCode('Rep. Dom.')).toBe('Rep. Dom.')
    expect([isCountry('HT'), isCountry('Rep. Dom.'), isCountry('XX')]).toEqual([true, false, false])
  })
})
