import { describe, expect, it } from 'vitest'
import { creditTermOptions } from './settingsOptions'

describe('creditTermOptions', () => {
  it('offers the usual terms and keeps a saved one that is not in the list', () => {
    expect(creditTermOptions(30).map((creditTermOption) => creditTermOption.value)).toEqual(['15', '30', '45', '60', '90'])
    expect(creditTermOptions(20).map((creditTermOption) => creditTermOption.value)).toEqual(['15', '20', '30', '45', '60', '90'])
    expect(creditTermOptions(null).map((creditTermOption) => creditTermOption.value)).toEqual(['15', '30', '45', '60', '90'])
  })
})
