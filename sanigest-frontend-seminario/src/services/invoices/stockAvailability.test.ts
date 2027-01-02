import { describe, expect, it } from 'vitest'
import { linesOverStock } from './stockAvailability'

describe('linesOverStock', () => {
  const lines = [
    { productId: 'a', quantity: '2' },
    { productId: 'b', quantity: '100' },
    { productId: 'a', quantity: '1.5' },
    { productId: 'c', quantity: '9' },
  ]

  it("adds up the product's lines and marks them all; without tracking or data there is no limit", () => {
    // a: 3.5 > 3; b: without tracking (null); c: unknown stock.
    expect(linesOverStock(lines, { a: '3', b: null })).toEqual([
      { index: 0, available: '3' }, { index: 2, available: '3' },
    ])
  })

  it('the exact quantity is enough and an invalid quantity does not count', () => {
    expect(linesOverStock(lines, { a: '3.5' })).toEqual([])
    expect(linesOverStock([{ productId: 'a', quantity: 'x' }], { a: '0' })).toEqual([])
  })

  it('negative stock leaves nothing available, and does not stop the company that allows it', () => {
    expect(linesOverStock([{ productId: 'a', quantity: '1' }], { a: '-3' })).toEqual([{ index: 0, available: '0' }])
    expect(linesOverStock(lines, { a: '-3', b: null }, true)).toEqual([])
  })
})
