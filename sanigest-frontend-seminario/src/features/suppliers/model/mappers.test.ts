import { describe, expect, it } from 'vitest'
import { toCreateSupplierRequest } from './mappers'
import { SUPPLIER_FORM_DEFAULTS, supplierSchema, type SupplierFormInput } from './schemas'

const toRequest = (overrides: Partial<SupplierFormInput>) =>
  toCreateSupplierRequest(supplierSchema.parse({ ...SUPPLIER_FORM_DEFAULTS, name: ' Distribuidora Sol ', taxId: '401007551', category: 'MAINTENANCE', ...overrides }))

describe('toCreateSupplierRequest', () => {
  it('omite los campos vacíos', () => {
    expect(toRequest({})).toEqual({
      name: 'Distribuidora Sol', taxId: '401007551', category: 'MAINTENANCE', supplyType: 'BOTH', paymentTerm: 'CASH', status: 'ACTIVE',
    })
  })

  it('normaliza el documento y el correo, y envía los opcionales con valor', () => {
    expect(toRequest({
      taxId: '401-00755-1', email: '  Compras@Sol.DO ', contactName: ' Luis ', phone: '809-555-1234',
      address: 'Av. 27 de Febrero', category: 'MAINTENANCE', notes: ' Entrega martes ',
    })).toEqual({
      name: 'Distribuidora Sol', taxId: '401007551', email: 'compras@sol.do', contactName: 'Luis', phone: '809-555-1234',
      address: 'Av. 27 de Febrero', category: 'MAINTENANCE', notes: 'Entrega martes', supplyType: 'BOTH',
      paymentTerm: 'CASH', status: 'ACTIVE',
    })
  })

  it('el plazo va como número con crédito y no se envía con Contado', () => {
    expect(toRequest({ paymentTerm: 'CREDIT', creditTermDays: '60', phone: '809-555-1234' }).creditTermDays).toBe(60)
    expect(toRequest({ paymentTerm: 'CASH', creditTermDays: '60' })).not.toHaveProperty('creditTermDays')
  })
})
