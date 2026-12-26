import { describe, expect, it } from 'vitest'
import { municipalityOptions, PROVINCES, provinceOptions } from './dominicanPlaces'

const NONE = { province: '', municipality: '' }
const values = (list: { value: string }[]) => list.map((o) => o.value)

describe('provincias y municipios', () => {
  it('las 31 provincias y el Distrito Nacional, con municipios sin repetir', () => {
    expect(PROVINCES).toHaveLength(32)
    const all = PROVINCES.map((p) => values(municipalityOptions(p, NONE)).slice(1))
    expect(all.every((list) => list.length > 0 && new Set(list).size === list.length)).toBe(true)
    expect(all.flat()).toHaveLength(157)
  })

  it('los municipios son los de la provincia; sin ella no hay ninguno', () => {
    expect(values(municipalityOptions('Peravia', NONE))).toEqual(['', 'Baní', 'Matanzas', 'Nizao'])
    expect(values(municipalityOptions('', NONE))).toEqual([''])
  })

  it('conserva lo guardado fuera de la lista, el municipio solo con su provincia', () => {
    const saved = { province: 'Stgo.', municipality: 'Santiago' }
    expect(values(provinceOptions(saved))).toContain('Stgo.')
    expect(values(municipalityOptions('Stgo.', saved))).toEqual(['', 'Santiago'])
    expect(values(municipalityOptions('Peravia', saved))).not.toContain('Santiago')
  })
})
