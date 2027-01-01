import { describe, expect, it } from 'vitest'
import { initialCompanySettings } from '@/test/companySettingsBackend'
import {
  companySettingsSchema, sectionOf, toFormValues,
  toValidationDetail, type CompanySettingsForm,
} from './companySettings'
import type { CompanySettingsSections } from '@/types/companySettings'

function settingsContract(): CompanySettingsSections {
  const { general, fiscal, finance, inventory, documents } = initialCompanySettings(1, 'Ferretería Sol')
  return structuredClone({ general, fiscal, finance, inventory, documents })
}

function createForm(): CompanySettingsForm {
  return structuredClone(toFormValues({ ...initialCompanySettings(1, 'Ferretería Sol'), companyId: 1 }))
}

function errorsOf(schema: typeof companySettingsSchema, data: unknown) {
  const result = schema.safeParse(data)
  if (result.success) return {}
  const errors: Record<string, string> = {}
  for (const issue of result.error.issues) errors[issue.path.join('.')] ??= issue.message
  return errors
}

describe('companySettingsSchema (contract)', () => {
  it('accepts the initial values, with the receipt list empty', () => {
    expect(errorsOf(companySettingsSchema, settingsContract())).toEqual({})
  })

  it('ITBIS: only the DGII rates', () => {
    for (const bad of ['17.00', '100.00', '18', '']) {
      const data = settingsContract()
      data.fiscal.itbisRate = bad as '18.00'
      expect(errorsOf(companySettingsSchema, data)['fiscal.itbisRate']).toBe('Debe ser 18, 16 o 0')
    }
  })

  it('credit term: integer 1–365', () => {
    for (const [days, valid] of [[1, true], [365, true], [0, false], [366, false], [30.5, false], [Number.NaN, false]] as const) {
      const data = settingsContract()
      data.finance.defaultCreditTermDays = days
      expect(errorsOf(companySettingsSchema, data)['finance.defaultCreditTermDays'] === undefined).toBe(valid)
    }
  })

  it('quantity decimals: 0–4', () => {
    const data = settingsContract() as unknown as { general: { quantityDecimals: number } }
    data.general.quantityDecimals = 5
    expect(errorsOf(companySettingsSchema, data)['general.quantityDecimals']).toBe('Debe estar entre 0 y 4')
  })

  it('rejects unknown or repeated receipts', () => {
    const data = settingsContract() as unknown as { fiscal: { enabledReceiptTypes: string[] } }
    data.fiscal.enabledReceiptTypes = ['B04']
    expect(errorsOf(companySettingsSchema, data)['fiscal.enabledReceiptTypes.0']).toBe('Valores permitidos: B01, B02, B14, B15')
    data.fiscal.enabledReceiptTypes = ['B01', 'B01']
    expect(errorsOf(companySettingsSchema, data)['fiscal.enabledReceiptTypes']).toBe('No repitas comprobantes')
  })

  it.each([
    ['cot-', 'Solo letras mayúsculas, números y guion'],
    ['', 'Es obligatorio'],
    ['ABCDEFGHIJK', 'Debe tener como máximo 10 caracteres'],
    ['CO T', 'Solo letras mayúsculas, números y guion'],
  ])('rejects the prefix %j', (prefix, message) => {
    const data = settingsContract()
    data.documents.quotePrefix = prefix
    expect(errorsOf(companySettingsSchema, data)['documents.quotePrefix']).toBe(message)
  })

  it('limits the text lengths', () => {
    const data = settingsContract()
    data.documents.invoiceDisplayName = 'a'.repeat(151)
    data.documents.invoiceFooter = 'a'.repeat(301)
    const errors = errorsOf(companySettingsSchema, data)
    expect(errors['documents.invoiceDisplayName']).toBe('Debe tener como máximo 150 caracteres')
    expect(errors['documents.invoiceFooter']).toBe('Debe tener como máximo 300 caracteres')
  })
})

describe('screen values', () => {
  it("shows the server's data as in the mockup", () => {
    const values = createForm()
    expect(values.fiscal.itbisRate).toBe('18.00')
    expect(values.fiscal.enabledReceiptTypes).toEqual([])
    const withReceipts = toFormValues({ ...initialCompanySettings(1), fiscal: { itbisRate: '16.00', invoicingMode: 'UNSET', enabledReceiptTypes: ['B01', 'B15'] } })
    expect(withReceipts.fiscal).toMatchObject({ itbisRate: '16.00', enabledReceiptTypes: ['B01', 'B15'] })
  })

  it('an empty number (NaN) is a range error', () => {
    const values = createForm() as unknown as { general: { quantityDecimals: number }; finance: { defaultCreditTermDays: number } }
    values.general.quantityDecimals = Number.NaN
    values.finance.defaultCreditTermDays = Number.NaN
    const errors = errorsOf(companySettingsSchema, values)
    expect(errors['general.quantityDecimals']).toBe('Debe estar entre 0 y 4')
    expect(errors['finance.defaultCreditTermDays']).toBe('Debe ser un número entero entre 1 y 365')
  })
})

describe('utilities', () => {

  it('sectionOf takes the section of the nested field', () => {
    expect(sectionOf('finance.defaultCreditTermDays')).toBe('finance')
    expect(sectionOf('desconocido')).toBe('general')
  })

  it("toValidationDetail produces the backend's format", () => {
    const data = settingsContract()
    data.documents.quotePrefix = 'cot'
    data.finance.defaultCreditTermDays = 400
    const result = companySettingsSchema.safeParse(data)
    expect(result.success).toBe(false)
    if (!result.success) {
      expect(toValidationDetail(result.error)).toBe(
        'finance.defaultCreditTermDays: Debe ser un número entero entre 1 y 365; documents.quotePrefix: Solo letras mayúsculas, números y guion')
    }
  })
})
