import { describe, expect, it } from 'vitest'
import { linesOverStock } from './stock'

describe('linesOverStock', () => {
  const lines = [
    { productId: 'a', quantity: '2' },
    { productId: 'b', quantity: '100' },
    { productId: 'a', quantity: '1.5' },
    { productId: 'c', quantity: '9' },
  ]

  it('suma las líneas del producto y marca todas; sin control o sin datos no se limita', () => {
    // a: 3.5 > 3; b: sin control (null); c: existencias desconocidas.
    expect(linesOverStock(lines, { a: '3', b: null })).toEqual([
      { index: 0, available: '3' }, { index: 2, available: '3' },
    ])
  })

  it('la cantidad exacta alcanza y una cantidad no válida no cuenta', () => {
    expect(linesOverStock(lines, { a: '3.5' })).toEqual([])
    expect(linesOverStock([{ productId: 'a', quantity: 'x' }], { a: '0' })).toEqual([])
  })
})
