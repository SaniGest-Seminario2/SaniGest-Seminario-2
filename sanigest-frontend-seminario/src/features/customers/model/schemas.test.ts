import { describe, expect, it } from 'vitest'
import { CUSTOMER_FORM_DEFAULTS, customerSchema, type CustomerFormInput } from './schemas'

const RNC = '401007551'
const CEDULA = '00113918205'

function errorsOf(overrides: Partial<CustomerFormInput>): Record<string, string> {
  const result = customerSchema.safeParse({ ...CUSTOMER_FORM_DEFAULTS, fullName: 'Ana', ...overrides })
  if (result.success) return {}
  return Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message]))
}

describe('customerSchema', () => {
  it('documento obligatorio con B01, B14 y B15; opcional con B02', () => {
    expect(errorsOf({ fiscalReceiptType: 'TAX_CREDIT' }).taxId).toBe('Es obligatorio para el comprobante B01')
    expect(errorsOf({ fiscalReceiptType: 'SPECIAL_REGIME' }).taxId).toBe('Es obligatorio para el comprobante B14')
    expect(errorsOf({ fiscalReceiptType: 'GOVERNMENTAL' }).taxId).toBe('Es obligatorio para el comprobante B15')
    expect(errorsOf({ fiscalReceiptType: 'FINAL_CONSUMER' })).toEqual({})
  })

  it('con Crédito o Ambas exige teléfono o correo; con Contado no', () => {
    expect(errorsOf({ paymentTerm: 'CREDIT' })).toEqual({ primaryPhone: 'Con crédito, indica un teléfono o un correo' })
    expect(errorsOf({ paymentTerm: 'BOTH', secondaryPhone: '829-555-1234' }).primaryPhone).toBe('Con crédito, indica un teléfono o un correo')
    expect(errorsOf({ paymentTerm: 'CREDIT', primaryPhone: '809-555-1234' })).toEqual({})
    expect(errorsOf({ paymentTerm: 'BOTH', email: 'ana@example.com' })).toEqual({})
    expect(errorsOf({ paymentTerm: 'CASH' })).toEqual({})
  })

  it('persona jurídica exige un RNC válido', () => {
    expect(errorsOf({ customerType: 'LEGAL_ENTITY', taxId: '401007552' }).taxId).toBe('Debe ser un RNC válido (9 dígitos)')
    expect(errorsOf({ customerType: 'LEGAL_ENTITY', taxId: CEDULA }).taxId).toBe('Debe ser un RNC válido (9 dígitos)')
    expect(errorsOf({ customerType: 'LEGAL_ENTITY', taxId: '4-01-00755-1' })).toEqual({})
  })

  it('persona física admite cédula o RNC válidos', () => {
    expect(errorsOf({ taxId: '001-1391820-5' })).toEqual({})
    expect(errorsOf({ taxId: RNC })).toEqual({})
    expect(errorsOf({ taxId: '00113918206' }).taxId).toBe('Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido')
  })

  it('teléfono', () => {
    expect(errorsOf({ primaryPhone: '(809) 555-1234' })).toEqual({})
    expect(errorsOf({ primaryPhone: '+1 809 555 1234' })).toEqual({})
    expect(errorsOf({ primaryPhone: '12345' }).primaryPhone).toBe('Debe ser un teléfono válido (10 dígitos con 809, 829 u 849, o internacional con + y código de país)')
    expect(errorsOf({ secondaryPhone: 'abc1234' }).secondaryPhone).toBeDefined()
  })

  it('correo', () => {
    expect(errorsOf({ email: 'ana@example.com' })).toEqual({})
    expect(errorsOf({ email: 'ana@' }).email).toBe('Debe ser un correo electrónico válido')
  })

  it('longitudes', () => {
    expect(errorsOf({ fullName: '' }).fullName).toBe('Es obligatorio')
    expect(errorsOf({ fullName: 'a'.repeat(201) }).fullName).toBe('Debe tener como máximo 200 caracteres')
    expect(errorsOf({ address: 'a'.repeat(301) }).address).toBe('Debe tener como máximo 300 caracteres')
    expect(errorsOf({ province: 'a'.repeat(101) }).province).toBe('Debe tener como máximo 100 caracteres')
    expect(errorsOf({ notes: 'a'.repeat(1001) }).notes).toBe('Debe tener como máximo 1000 caracteres')
    expect(errorsOf({ taxId: '1'.repeat(21) }).taxId).toBe('Debe tener como máximo 20 caracteres')
  })
})
