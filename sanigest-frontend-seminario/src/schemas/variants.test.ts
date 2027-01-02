import { describe, expect, it } from 'vitest'
import { EMPTY_DRAFT, variantProblems, type VariantsFormValues } from './variants'

const SIZE = { name: 'Talla', values: ['S', 'M'] }
const draft = (...values: string[]) => ({ ...EMPTY_DRAFT, values })
const problemsOf = (values: Partial<VariantsFormValues>, room?: number) => variantProblems({
  attributes: [SIZE], variants: [draft('S')], trackInventory: true, minStock: '2', ...values,
}, 2, room)

describe('form of the variants', () => {
  it('accepts what is empty: it comes from the item', () => {
    expect(problemsOf({})).toEqual({})
    expect(problemsOf({ trackInventory: false, minStock: '' })).toEqual({})
  })

  it('points at each field with the path of the server', () => {
    expect(problemsOf({ attributes: [SIZE, { name: 'talla', values: ['Rojo'] }, { name: '', values: [] }] })).toEqual({
      'attributes[1].name': 'Ya está en la lista', 'attributes[2].name': 'Es obligatorio', 'attributes[2].values': 'Es obligatorio',
    })
    expect(Object.keys(problemsOf({
      minStock: '',
      variants: [{ ...draft('S'), sku: 'CAM', price: '0', initialStock: '1.005' }, { ...draft('M'), sku: 'cam', barcode: 'a b', cost: '1.2.3' }],
    }))).toEqual(['variants[0].price', 'variants[0].initialStock', 'variants[1].sku', 'variants[1].barcode', 'variants[1].cost', 'minStock'])
  })

  it('needs at least one and no more than those that fit', () => {
    expect(problemsOf({ variants: [] })).toEqual({ variants: 'Elige al menos una variante' })
    expect(problemsOf({ variants: [draft('S'), draft('M')] }, 1)).toEqual({ variants: 'Puedes crear 1 variante más' })
  })
})
