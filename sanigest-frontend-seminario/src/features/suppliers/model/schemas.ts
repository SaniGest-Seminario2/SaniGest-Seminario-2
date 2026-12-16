import { z } from 'zod'
import { maxLengthMessage, optionalEmail, optionalPhone, optionalText, REQUIRED } from '@/shared/forms/fieldSchemas'
import { isValidTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { CREDIT_TERM_DAYS, SUPPLIER_CATEGORIES, SUPPLIER_PAYMENT_TERMS, SUPPLIER_STATUSES, SUPPLY_TYPES } from './types'

export const NAME_MAX = 200
export const NOTES_MAX = 1000
export const TAX_ID_MESSAGE = 'Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido'
export const CREDIT_TERM_REQUIRED = 'Selecciona el plazo de crédito'

const CREDIT_TERM_VALUES = CREDIT_TERM_DAYS.map(String) as ['15', '30', '60', '90']

/**
 * Campos del proveedor, sin reglas cruzadas. Lo usan el formulario y el mock (que agrega las del contrato), para que
 * ambos validen igual. Los selects llegan como texto: vacío = sin elegir.
 */
export const supplierFieldsSchema = z.object({
  name: z.string().trim().min(1, REQUIRED).max(NAME_MAX, maxLengthMessage(NAME_MAX)),
  taxId: optionalText(20).refine((v) => v === '' || isValidTaxId(normalizeTaxId(v)), TAX_ID_MESSAGE),
  contactName: optionalText(150),
  phone: optionalPhone,
  email: optionalEmail,
  address: optionalText(300),
  supplyType: z.enum(SUPPLY_TYPES, { error: REQUIRED }),
  category: z.union([z.literal(''), z.enum(SUPPLIER_CATEGORIES)], { error: 'Categoría no válida' }),
  paymentTerm: z.enum(SUPPLIER_PAYMENT_TERMS, { error: REQUIRED }),
  // Un select deshabilitado puede llegar como undefined: equivale a "No aplica".
  creditTermDays: z.union([z.literal(''), z.enum(CREDIT_TERM_VALUES)], { error: 'Plazo no válido' }).optional()
    .transform((v) => v ?? ''),
  status: z.enum(SUPPLIER_STATUSES, { error: REQUIRED }),
  notes: optionalText(NOTES_MAX),
})

/** Regla de `proveedores.js`: con Crédito o Ambas el plazo es obligatorio; con Contado no aplica. */
export const supplierSchema = supplierFieldsSchema.superRefine((values, ctx) => {
  if (values.paymentTerm !== 'CASH' && values.creditTermDays === '') {
    ctx.addIssue({ code: 'custom', path: ['creditTermDays'], message: CREDIT_TERM_REQUIRED })
  }
})

export type SupplierFormInput = z.input<typeof supplierSchema>
export type SupplierFormOutput = z.output<typeof supplierSchema>

export const SUPPLIER_FORM_DEFAULTS: SupplierFormInput = {
  name: '', taxId: '', contactName: '', phone: '', email: '', address: '',
  supplyType: 'BOTH', category: '', paymentTerm: 'CASH', creditTermDays: '', status: 'ACTIVE', notes: '',
}

export const SUPPLIER_FORM_FIELDS = Object.keys(SUPPLIER_FORM_DEFAULTS) as (keyof SupplierFormInput)[]
