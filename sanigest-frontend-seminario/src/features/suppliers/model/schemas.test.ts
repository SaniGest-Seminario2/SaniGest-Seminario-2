import { describe, expect, it } from 'vitest'
import { SUPPLIER_FORM_DEFAULTS, supplierSchema, type SupplierFormInput } from './schemas'

function errorsOf(overrides: Partial<SupplierFormInput>): Record<string, string> {
  const result = supplierSchema.safeParse({ ...SUPPLIER_FORM_DEFAULTS, name: 'Distribuidora Sol', taxId: '401007551', category: 'MAINTENANCE', ...overrides })
  if (result.success) return {}
  return Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message]))
}

describe('supplierSchema', () => {
  it('nombre obligatorio y como máximo 200 caracteres', () => {
    expect(errorsOf({ name: '  ' }).name).toBe('Es obligatorio')
    expect(errorsOf({ name: 'a'.repeat(201) }).name).toBe('Debe tener como máximo 200 caracteres')
    expect(errorsOf({ name: 'a'.repeat(200) })).toEqual({})
  })

  it('documento obligatorio: cédula o RNC válidos (acepta guiones)', () => {
    expect(errorsOf({ taxId: '' })).toEqual({ taxId: 'Es obligatorio' })
    expect(errorsOf({ taxId: '401-00755-1' })).toEqual({})
    expect(errorsOf({ taxId: '001-1391820-5' })).toEqual({})
    expect(errorsOf({ taxId: '401007552' }).taxId).toBe('Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido')
  })

  it('categoría principal obligatoria', () => {
    expect(Object.keys(errorsOf({ category: '' }))).toEqual(['category'])
  })

  it('teléfono y correo con las reglas de clientes', () => {
    expect(errorsOf({ phone: '(809) 555-1234', email: 'compras@sol.do' })).toEqual({})
    expect(errorsOf({ phone: '12345' }).phone).toBe('Debe ser un teléfono válido (10 dígitos con 809, 829 u 849, o internacional con + y código de país)')
    expect(errorsOf({ email: 'compras@' }).email).toBe('Debe ser un correo electrónico válido')
  })

  it('plazo obligatorio con Crédito o Ambas y sin plazo con Contado', () => {
    expect(errorsOf({ paymentTerm: 'CREDIT' }).creditTermDays).toBe('Selecciona el plazo de crédito')
    expect(errorsOf({ paymentTerm: 'BOTH' }).creditTermDays).toBe('Selecciona el plazo de crédito')
    expect(errorsOf({ paymentTerm: 'CREDIT', creditTermDays: '30', phone: '809-555-1234' })).toEqual({})
    expect(errorsOf({ paymentTerm: 'CASH', creditTermDays: '' })).toEqual({})
    expect(errorsOf({ paymentTerm: 'CASH', creditTermDays: undefined })).toEqual({})
  })

  it('con Crédito o Ambas exige teléfono o correo', () => {
    expect(errorsOf({ paymentTerm: 'CREDIT', creditTermDays: '30' })).toEqual({ phone: 'Con crédito, indica un teléfono o un correo' })
    expect(errorsOf({ paymentTerm: 'BOTH', creditTermDays: '30', email: 'ventas@sol.do' })).toEqual({})
  })

  it('longitudes de los demás campos', () => {
    expect(errorsOf({ contactName: 'a'.repeat(151) }).contactName).toBe('Debe tener como máximo 150 caracteres')
    expect(errorsOf({ address: 'a'.repeat(301) }).address).toBe('Debe tener como máximo 300 caracteres')
    expect(errorsOf({ notes: 'a'.repeat(1001) }).notes).toBe('Debe tener como máximo 1000 caracteres')
  })
})
