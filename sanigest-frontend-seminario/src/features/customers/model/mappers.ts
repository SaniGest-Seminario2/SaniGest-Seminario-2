import { formatTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import type { CustomerFormInput, CustomerFormOutput } from './schemas'
import type { CreateCustomerRequest, CustomerDetail } from './types'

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

/** Detalle → valores del formulario. El documento va ya formateado, para que salir del campo no cuente como cambio. */
export function toCustomerFormValues(customer: CustomerDetail): CustomerFormInput {
  return {
    customerType: customer.customerType,
    fullName: customer.fullName,
    taxId: formatTaxId(customer.taxId),
    primaryPhone: customer.primaryPhone ?? '',
    email: customer.email ?? '',
    secondaryPhone: customer.secondaryPhone ?? '',
    address: customer.address ?? '',
    province: customer.province ?? '',
    municipality: customer.municipality ?? '',
    country: customer.country ?? '',
    fiscalReceiptType: customer.fiscalReceiptType,
    paymentTerm: customer.paymentTerm,
    category: customer.category,
    status: customer.status,
    notes: customer.notes ?? '',
  }
}
