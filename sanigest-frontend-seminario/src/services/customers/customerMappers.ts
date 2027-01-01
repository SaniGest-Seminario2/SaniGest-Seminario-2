import { formatTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import type { CustomerFormInput, CustomerFormOutput } from '@/schemas/customers'
import type { CreateCustomerRequest, CustomerDetail } from '@/types/customers'

const TEXT_FIELDS = ['primaryPhone', 'secondaryPhone', 'address', 'province', 'municipality', 'country', 'notes'] as const

/**
 * Form → body of the POST. An empty optional field is not sent (the gateway rejects properties that are not allowed
 * and the server sets the default values). The document goes with digits only and the email in lowercase.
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

/** Detail → form values. The document goes already formatted, so that leaving the field does not count as a change. */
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
