import { describe, expect, it } from 'vitest'
import { municipalityOptions, PROVINCES, provinceOptions } from './dominicanPlaces'

const NONE = { province: '', municipality: '' }
const values = (list: { value: string }[]) => list.map((o) => o.value)

describe('provinces and municipalities', () => {
  it('the 31 provinces and the Distrito Nacional, with no repeated municipalities', () => {
    expect(PROVINCES).toHaveLength(32)
    const all = PROVINCES.map((p) => values(municipalityOptions(p, NONE)).slice(1))
    expect(all.every((list) => list.length > 0 && new Set(list).size === list.length)).toBe(true)
    expect(all.flat()).toHaveLength(157)
  })

  it("the municipalities are the province's; without one there are none", () => {
    expect(values(municipalityOptions('Peravia', NONE))).toEqual(['', 'Baní', 'Matanzas', 'Nizao'])
    expect(values(municipalityOptions('', NONE))).toEqual([''])
  })

  it('keeps what was saved outside the list, the municipality only with its province', () => {
    const saved = { province: 'Stgo.', municipality: 'Santiago' }
    expect(values(provinceOptions(saved))).toContain('Stgo.')
    expect(values(municipalityOptions('Stgo.', saved))).toEqual(['', 'Santiago'])
    expect(values(municipalityOptions('Peravia', saved))).not.toContain('Santiago')
  })
})
