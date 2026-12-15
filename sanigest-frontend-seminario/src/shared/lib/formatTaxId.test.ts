import { describe, expect, it } from 'vitest'
import { formatTaxId } from './formatTaxId'

describe('formatTaxId', () => {
  it('formatea RNC y cédula', () => {
    expect(formatTaxId('131234567')).toBe('1-31-23456-7')
    expect(formatTaxId('00112345678')).toBe('001-1234567-8')
  })

  it('deja igual lo que no reconoce', () => {
    expect(formatTaxId('12345')).toBe('12345')
    expect(formatTaxId(null)).toBe('')
  })
})
