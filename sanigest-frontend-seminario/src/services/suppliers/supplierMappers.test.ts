import { describe, expect, it } from 'vitest'
import { toCreateSupplierRequest } from './supplierMappers'
import { SUPPLIER_FORM_DEFAULTS, supplierSchema, type SupplierFormInput } from '@/schemas/suppliers'

const toRequest = (overrides: Partial<SupplierFormInput>) =>
  toCreateSupplierRequest(supplierSchema.parse({ ...SUPPLIER_FORM_DEFAULTS, name: ' Distribuidora Sol ', taxId: '401007551', category: 'MAINTENANCE', ...overrides }))

describe('toCreateSupplierRequest', () => {
  it('omits empty fields', () => {
    expect(toRequest({})).toEqual({
      name: 'Distribuidora Sol', taxId: '401007551', category: 'MAINTENANCE', supplyType: 'BOTH', paymentTerm: 'CASH', status: 'ACTIVE',
    })
  })

  it('normalizes the document and the email, and sends the optional fields that have a value', () => {
    expect(toRequest({
      taxId: '401-00755-1', email: '  Compras@Sol.DO ', contactName: ' Luis ', phone: '809-555-1234',
      address: 'Av. 27 de Febrero', category: 'MAINTENANCE', notes: ' Entrega martes ',
    })).toEqual({
      name: 'Distribuidora Sol', taxId: '401007551', email: 'compras@sol.do', contactName: 'Luis', phone: '809-555-1234',
      address: 'Av. 27 de Febrero', category: 'MAINTENANCE', notes: 'Entrega martes', supplyType: 'BOTH',
      paymentTerm: 'CASH', status: 'ACTIVE',
    })
  })

  it('the term goes as a number with credit and is not sent with Contado', () => {
    expect(toRequest({ paymentTerm: 'CREDIT', creditTermDays: '60', phone: '809-555-1234' }).creditTermDays).toBe(60)
    expect(toRequest({ paymentTerm: 'CASH', creditTermDays: '60' })).not.toHaveProperty('creditTermDays')
  })
})
