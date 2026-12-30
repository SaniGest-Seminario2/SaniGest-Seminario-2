import { describe, expect, it } from 'vitest'
import { formatMoney, formatMoneyAmount, normalizeMoney, sanitizeMoneyDraft } from './money'

describe('normalizeMoney', () => {
  it.each([
    ['1234.5', '1234.50'],
    ['1,234.5', '1234.50'],
    ['RD$ 1,234.56', '1234.56'],
    ['', '0.00'],
    ['  ', '0.00'],
    ['.', '0.00'],
    ['.5', '0.50'],
    ['7.', '7.00'],
    ['0007', '7.00'],
    ['0.10', '0.10'],
  ])('%j → %j', (input, expected) => {
    expect(normalizeMoney(input)).toBe(expected)
  })

  it('rounds HALF_UP on the string, without going through double', () => {
    expect(normalizeMoney('1.005')).toBe('1.01') // parseFloat would give 1.00
    expect(normalizeMoney('1.004')).toBe('1.00')
    expect(normalizeMoney('9.995')).toBe('10.00')
    expect(normalizeMoney('99999999999.999')).toBe('100000000000.00')
    expect(normalizeMoney('12345678901234567.89')).toBe('12345678901234567.89') // without loss of precision
  })

  it.each(['-1', 'abc', '1.2.3', '1e3'])('rejects %j', (input) => {
    expect(normalizeMoney(input)).toBeNull()
  })
})

describe('formatMoney', () => {
  it('formats in es-DO with a prefix', () => {
    expect(formatMoney('1234.5')).toBe('RD$ 1,234.50')
    expect(formatMoney('0')).toBe('RD$ 0.00')
    expect(formatMoney('1234567.891')).toBe('RD$ 1,234,567.89')
    expect(formatMoneyAmount('999')).toBe('999.00')
  })

  it('returns an invalid value as is', () => {
    expect(formatMoneyAmount('abc')).toBe('abc')
  })
})

describe('sanitizeMoneyDraft', () => {
  it('leaves digits, one point and up to 2 decimals', () => {
    expect(sanitizeMoneyDraft('1,234.5')).toBe('1234.5')
    expect(sanitizeMoneyDraft('-12')).toBe('12')
    expect(sanitizeMoneyDraft('1.234')).toBe('1.23')
    expect(sanitizeMoneyDraft('1.2.3')).toBe('1.23')
    expect(sanitizeMoneyDraft('12a3')).toBe('123')
    expect(sanitizeMoneyDraft('12345678901234567')).toBe('1234567890123')
  })
})
