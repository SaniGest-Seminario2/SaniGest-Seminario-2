import { normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import type { CustomerFormOutput } from './schemas'
import type { CreateCustomerRequest } from './types'

const TEXT_FIELDS = ['primaryPhone', 'secondaryPhone', 'address', 'province', 'municipality', 'country', 'notes'] as const

/**
 * Formulario → cuerpo del POST. Un campo opcional vacío no se envía (el gateway rechaza propiedades no permitidas y
 * los valores por defecto los pone el servidor). El documento va solo con dígitos y el correo en minúsculas.
 */
export function toCreateCustomerRequest(values: CustomerFormOutput): CreateCustomerRequest {
  const request: CreateCustomerRequest = {
    customerType: values.customerType,
    fullName: values.fullName.trim(),
    fiscalReceiptType: values.fiscalReceiptType,
    paymentTerm: values.paymentTerm,
    category: values.category,
    status: values.status,
  }
  const taxId = normalizeTaxId(values.taxId)
  if (taxId) request.taxId = taxId
  const email = values.email.trim().toLowerCase()
  if (email) request.email = email
  for (const field of TEXT_FIELDS) {
    const value = values[field].trim()
    if (value) request[field] = value
  }
  return request
}
