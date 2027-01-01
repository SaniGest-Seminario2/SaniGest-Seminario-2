import { describe, expect, it } from 'vitest'
import { municipalityOptions, PROVINCES, provinceOptions } from './dominicanPlaces'

const NONE = { province: '', municipality: '' }
const valuesOf = (list: { value: string }[]) => list.map((option) => option.value)

describe('provinces and municipalities', () => {
  it('the 31 provinces and the Distrito Nacional, with no repeated municipalities', () => {
    expect(PROVINCES).toHaveLength(32)
    const all = PROVINCES.map((part) => valuesOf(municipalityOptions(part, NONE)).slice(1))
    expect(all.every((list) => list.length > 0 && new Set(list).size === list.length)).toBe(true)
    expect(all.flat()).toHaveLength(157)
  })

  it("the municipalities are the province's; without one there are none", () => {
    expect(valuesOf(municipalityOptions('Peravia', NONE))).toEqual(['', 'Baní', 'Matanzas', 'Nizao'])
    expect(valuesOf(municipalityOptions('', NONE))).toEqual([''])
  })

  it('keeps what was saved outside the list, the municipality only with its province', () => {
    const saved = { province: 'Stgo.', municipality: 'Santiago' }
    expect(valuesOf(provinceOptions(saved))).toContain('Stgo.')
    expect(valuesOf(municipalityOptions('Stgo.', saved))).toEqual(['', 'Santiago'])
    expect(valuesOf(municipalityOptions('Peravia', saved))).not.toContain('Santiago')
  })
})
