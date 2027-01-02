import { describe, expect, it } from 'vitest'
import type { UnitConversion } from '@/types/products'
import { factorOf, fromOwnUnit, ownUnitPrice, ownUnitQuantity, priceOfUnit, toOwnUnit, unitLabel, unitOfBarcode } from './units'

const BOX: UnitConversion = { unit: 'BOX', factor: '12', barcode: '746A', forSale: true, forPurchase: true }

describe('units of a product', () => {
  it('a quantity moves the stock in the product\'s own unit', () => {
    expect(toOwnUnit('2', '12')).toBe('24')
    expect(toOwnUnit('1.5', '0.25')).toBe('0.375')
    expect(ownUnitQuantity({ quantity: '1,000', unitFactor: '12' })).toBe('12000')
    expect(ownUnitQuantity({ quantity: '3' })).toBe('3')
    expect(ownUnitQuantity({ quantity: 'x', unitFactor: '12' })).toBeNull()
  })

  it('each of the pieces of a box is a whole one', () => {
    for (let pieces = 1; pieces <= 12; pieces++) expect(toOwnUnit(fromOwnUnit(String(pieces), '12', 'HALF_UP'), '12')).toBe(String(pieces))
    expect(toOwnUnit('0.1234', '12')).toBe('1.4808')
  })

  it('what is left in the stock is never rounded up', () => {
    expect(fromOwnUnit('23', '12')).toBe('1.9166')
    expect(fromOwnUnit('24', '12')).toBe('2')
  })

  it('the price goes from one unit to the other and back', () => {
    expect(priceOfUnit('100.00', '12')).toBe('1200.00')
    expect(priceOfUnit('10.00', '0.333333')).toBe('3.33')
    expect(priceOfUnit(ownUnitPrice('1000.00', '12'), '12')).toBe('1000.00')
    expect(priceOfUnit(ownUnitPrice('1000.00', '12'))).toBe('83.33')
    expect(ownUnitPrice('350.00')).toBe('350.00')
  })

  it('takes the factor of the catalog, or the one the document has if the unit is no longer there', () => {
    expect(factorOf([BOX], { unit: 'BOX', unitFactor: '10' })).toBe('12')
    expect(factorOf([], { unit: 'BOX', unitFactor: '10' })).toBe('10')
    expect(factorOf([BOX], {})).toBe('1')
  })

  it('finds the unit of a barcode and says its name', () => {
    expect(unitOfBarcode([BOX], ' 746a ')).toBe(BOX)
    expect(unitOfBarcode([{ ...BOX, barcode: null }], '746A')).toBeUndefined()
    expect(unitLabel('BOX', '12')).toBe('Caja de 12')
    expect(unitLabel('UNIT')).toBe('Unidad')
  })
})
