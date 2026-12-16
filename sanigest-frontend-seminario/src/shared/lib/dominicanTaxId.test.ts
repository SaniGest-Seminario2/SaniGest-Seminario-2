import { describe, expect, it } from 'vitest'
import {
  formatTaxId, isValidCedula, isValidRnc, isValidTaxId, normalizeTaxId, taxIdLabel,
} from './dominicanTaxId'

describe('formatTaxId', () => {
  it('formatea un RNC de 9 dígitos', () => {
    expect(formatTaxId('131234567')).toBe('131-23456-7')
  })

  it('formatea una cédula de 11 dígitos', () => {
    expect(formatTaxId('22344555553')).toBe('223-4455555-3')
  })

  it('deja igual otra longitud', () => {
    expect(formatTaxId('12345')).toBe('12345')
    expect(formatTaxId(null)).toBe('')
  })

  it('etiqueta según la longitud', () => {
    expect(taxIdLabel('131234567')).toBe('RNC')
    expect(taxIdLabel('22344555553')).toBe('Cédula')
  })
})

/** Mismos casos que `DominicanTaxIdTest.java`. */
describe('validación de RNC y cédula', () => {
  it('RNC', () => {
    expect(isValidRnc('401007551')).toBe(true)
    expect(isValidRnc('4-01-00755-1')).toBe(true)
    expect(isValidRnc('401007552')).toBe(false)
  })

  it('cédula', () => {
    expect(isValidCedula('00113918205')).toBe(true)
    expect(isValidCedula('001-1391820-5')).toBe(true)
    expect(isValidCedula('00113918206')).toBe(false)
    expect(isValidCedula('0011391820')).toBe(false)
  })

  it('un RNC no es una cédula válida', () => {
    expect(isValidCedula('401007551')).toBe(false)
    expect(isValidTaxId('401007551')).toBe(true)
    expect(isValidTaxId('00113918205')).toBe(true)
    expect(isValidTaxId('401007552')).toBe(false)
  })

  it('normaliza', () => {
    expect(normalizeTaxId(' 001-1391820-5 ')).toBe('00113918205')
    expect(normalizeTaxId('  ')).toBeNull()
    expect(normalizeTaxId(null)).toBeNull()
  })
})
