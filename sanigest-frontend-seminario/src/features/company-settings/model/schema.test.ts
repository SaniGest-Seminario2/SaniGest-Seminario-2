import { describe, expect, it } from 'vitest'
import { initialCompanySettings } from '../support/companySettingsBackend'
import {
  companySettingsFormSchema, companySettingsSchema, isValidRate, parseReceiptTypes, sectionOf, toFormValues,
  toValidationDetail, type CompanySettingsForm,
} from './schema'
import type { CompanySettingsSections } from './types'

function contract(): CompanySettingsSections {
  const { general, fiscal, finance, inventory, documents } = initialCompanySettings(1, 'Ferretería Sol')
  return structuredClone({ general, fiscal, finance, inventory, documents })
}

function form(): CompanySettingsForm {
  return structuredClone(toFormValues({ ...initialCompanySettings(1, 'Ferretería Sol'), companyId: 1 }))
}

function errorsOf(schema: typeof companySettingsSchema | typeof companySettingsFormSchema, data: unknown) {
  const result = schema.safeParse(data)
  if (result.success) return {}
  const errors: Record<string, string> = {}
  for (const issue of result.error.issues) errors[issue.path.join('.')] ??= issue.message
  return errors
}

describe('companySettingsSchema (contrato)', () => {
  it('acepta los valores iniciales, con la lista de comprobantes vacía', () => {
    expect(errorsOf(companySettingsSchema, contract())).toEqual({})
  })

  it('ITBIS: string decimal 0–100 con hasta 2 decimales', () => {
    for (const ok of ['0', '18.00', '16', '100', '100.00', '7.5']) expect(isValidRate(ok)).toBe(true)
    for (const bad of ['100.01', '101', '-1', '18.123', 'abc', '']) expect(isValidRate(bad)).toBe(false)
    const data = contract()
    data.fiscal.itbisRate = '120'
    expect(errorsOf(companySettingsSchema, data)['fiscal.itbisRate']).toBe('Debe estar entre 0 y 100, con hasta 2 decimales')
  })

  it('plazo de crédito: entero 1–365', () => {
    for (const [days, valid] of [[1, true], [365, true], [0, false], [366, false], [30.5, false], [Number.NaN, false]] as const) {
      const data = contract()
      data.finance.defaultCreditTermDays = days
      expect(errorsOf(companySettingsSchema, data)['finance.defaultCreditTermDays'] === undefined).toBe(valid)
    }
  })

  it('decimales en cantidades: 0–4', () => {
    const data = contract() as unknown as { general: { quantityDecimals: number } }
    data.general.quantityDecimals = 5
    expect(errorsOf(companySettingsSchema, data)['general.quantityDecimals']).toBe('Debe estar entre 0 y 4')
  })

  it('rechaza comprobantes desconocidos o repetidos', () => {
    const data = contract() as unknown as { fiscal: { enabledReceiptTypes: string[] } }
    data.fiscal.enabledReceiptTypes = ['B03']
    expect(errorsOf(companySettingsSchema, data)['fiscal.enabledReceiptTypes.0']).toBe('Valores permitidos: B01, B02, B04, B14, B15')
    data.fiscal.enabledReceiptTypes = ['B01', 'B01']
    expect(errorsOf(companySettingsSchema, data)['fiscal.enabledReceiptTypes']).toBe('No repitas comprobantes')
  })

  it.each([
    ['cot-', 'Solo letras mayúsculas, números y guion'],
    ['', 'Es obligatorio'],
    ['ABCDEFGHIJK', 'Debe tener como máximo 10 caracteres'],
    ['CO T', 'Solo letras mayúsculas, números y guion'],
  ])('rechaza el prefijo %j', (prefix, message) => {
    const data = contract()
    data.documents.quotePrefix = prefix
    expect(errorsOf(companySettingsSchema, data)['documents.quotePrefix']).toBe(message)
  })

  it('limita las longitudes de los textos', () => {
    const data = contract()
    data.inventory.mainWarehouseName = 'a'.repeat(101)
    data.documents.invoiceDisplayName = 'a'.repeat(151)
    data.documents.invoiceFooter = 'a'.repeat(301)
    const errors = errorsOf(companySettingsSchema, data)
    expect(errors['inventory.mainWarehouseName']).toBe('Debe tener como máximo 100 caracteres')
    expect(errors['documents.invoiceDisplayName']).toBe('Debe tener como máximo 150 caracteres')
    expect(errors['documents.invoiceFooter']).toBe('Debe tener como máximo 300 caracteres')
  })

  it('exige dinero ≥ 0 con 2 decimales', () => {
    const data = contract()
    data.finance.openingCash = '-1.00'
    data.finance.openingBank = '12.5'
    const errors = errorsOf(companySettingsSchema, data)
    expect(errors['finance.openingCash']).toBe('No puede ser negativo')
    expect(errors['finance.openingBank']).toBe('Debe ser un monto válido con 2 decimales')
  })

  it('valida la fecha de apertura', () => {
    const data = contract()
    data.finance.openingDate = '2026-02-30'
    expect(errorsOf(companySettingsSchema, data)['finance.openingDate']).toBe('Debe ser una fecha válida')
  })
})

describe('companySettingsFormSchema (pantalla)', () => {
  it('muestra los datos del servidor como en la maqueta', () => {
    const values = form()
    expect(values.fiscal.itbisRate).toBe('18')
    expect(values.fiscal.enabledReceiptTypes).toBe('')
    const withReceipts = toFormValues({ ...initialCompanySettings(1), fiscal: { itbisRate: '18.50', invoicingMode: 'UNSET', enabledReceiptTypes: ['B01', 'B15'] } })
    expect(withReceipts.fiscal).toMatchObject({ itbisRate: '18.5', enabledReceiptTypes: 'B01, B15' })
  })

  it('convierte comprobantes e ITBIS al contrato', () => {
    const values = form()
    values.fiscal.enabledReceiptTypes = 'b01 b02,B01'
    values.fiscal.itbisRate = '16'
    const result = companySettingsFormSchema.safeParse(values)
    expect(result.success).toBe(true)
    if (result.success) {
      expect(result.data.fiscal.enabledReceiptTypes).toEqual(['B01', 'B02'])
      expect(result.data.fiscal.itbisRate).toBe('16.00')
      expect(companySettingsSchema.safeParse(result.data).success).toBe(true)
    }
  })

  it('comprobantes fuera de la lista: error en el campo de texto', () => {
    const values = form()
    values.fiscal.enabledReceiptTypes = 'B01, B03'
    expect(errorsOf(companySettingsFormSchema, values)['fiscal.enabledReceiptTypes']).toBe('Valores permitidos: B01, B02, B04, B14, B15')
  })

  it('un número vacío (NaN) es un error de rango', () => {
    const values = form() as unknown as { general: { quantityDecimals: number }; finance: { defaultCreditTermDays: number } }
    values.general.quantityDecimals = Number.NaN
    values.finance.defaultCreditTermDays = Number.NaN
    const errors = errorsOf(companySettingsFormSchema, values)
    expect(errors['general.quantityDecimals']).toBe('Debe estar entre 0 y 4')
    expect(errors['finance.defaultCreditTermDays']).toBe('Debe ser un número entero entre 1 y 365')
  })
})

describe('utilidades', () => {
  it('parseReceiptTypes', () => {
    expect(parseReceiptTypes('b01 b02,B01')).toEqual(['B01', 'B02'])
    expect(parseReceiptTypes('B15,, B01')).toEqual(['B01', 'B15'])
    expect(parseReceiptTypes('')).toEqual([])
    expect(parseReceiptTypes('B03')).toBeNull()
  })

  it('sectionOf toma la sección del campo anidado', () => {
    expect(sectionOf('finance.openingCash')).toBe('finance')
    expect(sectionOf('desconocido')).toBe('general')
  })

  it('toValidationDetail produce el formato del backend', () => {
    const data = contract()
    data.documents.quotePrefix = 'cot'
    data.finance.openingCash = '-5.00'
    const result = companySettingsSchema.safeParse(data)
    expect(result.success).toBe(false)
    if (!result.success) {
      expect(toValidationDetail(result.error)).toBe(
        'finance.openingCash: No puede ser negativo; documents.quotePrefix: Solo letras mayúsculas, números y guion')
    }
  })
})
