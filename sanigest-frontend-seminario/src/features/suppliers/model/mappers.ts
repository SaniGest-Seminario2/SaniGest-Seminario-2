import { normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import type { SupplierFormOutput } from './schemas'
import type { CreateSupplierRequest, CreditTermDays } from './types'

const TEXT_FIELDS = ['contactName', 'phone', 'address', 'notes'] as const

/**
 * Formulario → cuerpo del POST. Un campo opcional vacío no se envía; el documento va solo con dígitos y el correo en
 * minúsculas. Con Contado no se envía el plazo: el contrato lo prohíbe.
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
