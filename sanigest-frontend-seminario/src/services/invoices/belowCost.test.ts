import { describe, expect, it } from 'vitest'
import { belowCostNotice } from './belowCost'

describe('selling below cost', () => {
  it('counts the discount of the line, and the cost itself is not below', () => {
    expect(belowCostNotice({ unitPrice: '100.00', discountPercent: '' }, '90.00')).toBeNull()
    expect(belowCostNotice({ unitPrice: '100.00', discountPercent: '10' }, '90.00')).toBeNull()
    expect(belowCostNotice({ unitPrice: '100.00', discountPercent: '11' }, '90.00'))
      .toBe('Se vende a RD$ 89.00 sin ITBIS, por debajo del costo (RD$ 90.00).')
  })
  it('compares a box with what its units cost', () => {
    expect(belowCostNotice({ unitPrice: '1080.00', discountPercent: '', unitFactor: '12' }, '90.00')).toBeNull()
    expect(belowCostNotice({ unitPrice: '1000.00', discountPercent: '', unitFactor: '12' }, '90.00')).toContain('RD$ 1,080.00')
  })
  it('says nothing to whoever cannot see the cost', () => {
    expect(belowCostNotice({ unitPrice: '1.00', discountPercent: '' }, null)).toBeNull()
    expect(belowCostNotice({ unitPrice: '1.00', discountPercent: '' }, undefined)).toBeNull()
  })
})
