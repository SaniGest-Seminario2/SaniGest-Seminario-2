import { describe, expect, it } from 'vitest'
import { toCreateCustomerRequest } from './customerMappers'
import { CUSTOMER_FORM_DEFAULTS, type CustomerFormOutput } from '@/schemas/customers'

const base = { ...CUSTOMER_FORM_DEFAULTS, fullName: 'Ana Pérez' } as CustomerFormOutput

describe('toCreateCustomerRequest', () => {
  it('omits empty fields', () => {
    expect(toCreateCustomerRequest({ ...base, country: '' })).toEqual({
      customerType: 'INDIVIDUAL', fullName: 'Ana Pérez', fiscalReceiptType: 'FINAL_CONSUMER', paymentTerm: 'CASH',
      category: 'REGULAR', status: 'ACTIVE',
    })
  })

  it('normalizes the document and lowercases the email', () => {
    const request = toCreateCustomerRequest({ ...base, taxId: '001-1391820-5', email: '  Ana@Example.COM ', primaryPhone: ' 809-555-1234 ' })
    expect(request.taxId).toBe('00113918205')
    expect(request.email).toBe('ana@example.com')
    expect(request.primaryPhone).toBe('809-555-1234')
    expect(request.country).toBe('DO')
  })
})
