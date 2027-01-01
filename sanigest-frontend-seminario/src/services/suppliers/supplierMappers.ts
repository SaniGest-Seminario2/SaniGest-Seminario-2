import { formatTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import type { SupplierFormInput, SupplierFormOutput } from '@/schemas/suppliers'
import type { CreateSupplierRequest, CreditTermDays, SupplierDetail } from '@/types/suppliers'

const TEXT_FIELDS = ['contactName', 'phone', 'address', 'notes'] as const

/**
 * Form → body of the POST. An empty optional field is not sent; the document goes with digits only and the email in
 * lowercase. With Contado the term is not sent: the contract forbids it.
 */
export function toCreateSupplierRequest(values: SupplierFormOutput): CreateSupplierRequest {
  const request: CreateSupplierRequest = {
    name: values.name.trim(),
    supplyType: values.supplyType,
    paymentTerm: values.paymentTerm,
    status: values.status,
  }
  const taxId = normalizeTaxId(values.taxId)
  if (taxId) request.taxId = taxId
  const email = values.email.trim().toLowerCase()
  if (email) request.email = email
  if (values.category) request.category = values.category
  if (values.paymentTerm !== 'CASH' && values.creditTermDays) {
    request.creditTermDays = Number(values.creditTermDays) as CreditTermDays
  }
  for (const field of TEXT_FIELDS) {
    const value = values[field].trim()
    if (value) request[field] = value
  }
  return request
}

/** Detail → form values. The document goes already formatted, so that leaving the field does not count as a change. */
export function toSupplierFormValues(supplier: SupplierDetail): SupplierFormInput {
  return {
    name: supplier.name,
    taxId: formatTaxId(supplier.taxId),
    contactName: supplier.contactName ?? '',
    phone: supplier.phone ?? '',
    email: supplier.email ?? '',
    address: supplier.address ?? '',
    supplyType: supplier.supplyType ?? 'BOTH',
    category: supplier.category ?? '',
    paymentTerm: supplier.paymentTerm ?? 'CASH',
    creditTermDays: supplier.creditTermDays ? (String(supplier.creditTermDays) as SupplierFormInput['creditTermDays']) : '',
    status: supplier.status ?? 'ACTIVE',
    notes: supplier.notes ?? '',
  }
}
