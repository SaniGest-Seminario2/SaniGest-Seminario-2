import { describe, expect, it } from 'vitest'
import { addQuantities, formatQuantity, formatSignedQuantity } from './quantity'

describe('addQuantities', () => {
  it('adds without going through number and normalizes', () => {
    expect(addQuantities('0', '2')).toBe('2')
    expect(addQuantities('1.5', '2.25')).toBe('3.75')
    expect(addQuantities('0.1', '0.2')).toBe('0.3')
    expect(addQuantities('0.5', '0.5')).toBe('1')
    expect(addQuantities('0.0001', '0')).toBe('0.0001')
  })
})

it('formats negative stock with its sign and thousands', () => {
  expect([formatQuantity('-1250.50'), formatQuantity('-3'), formatQuantity('1250.50')]).toEqual(['−1,250.5', '−3', '1,250.5'])
  expect([formatSignedQuantity('-2.5'), formatSignedQuantity('0'), formatSignedQuantity('120')]).toEqual(['−2.5', '0', '+120'])
})
