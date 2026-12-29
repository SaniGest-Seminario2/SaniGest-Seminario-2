import { z } from 'zod'
import { CREDIT_CONTACT_REQUIRED, maxLengthMessage, optionalEmail, optionalPhone, optionalText, REQUIRED, TAX_ID_MESSAGE } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { isValidTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { CREDIT_TERM_DAYS, SUPPLIER_CATEGORIES, SUPPLIER_PAYMENT_TERMS, SUPPLIER_STATUSES, SUPPLY_TYPES } from './types'

const t = translator('suppliers')
const common = translator('common')

export const NAME_MAX = 200
export const NOTES_MAX = 1000
export const CREDIT_TERM_REQUIRED = t('creditTermRequired')

const CREDIT_TERM_VALUES = CREDIT_TERM_DAYS.map(String) as ['15', '30', '60', '90']

/**
 * Campos del proveedor, sin reglas cruzadas. Lo usan el formulario y el mock (que agrega las del contrato), para que
 * ambos validen igual. Los selects llegan como texto: vacío = sin elegir.
 */
export const supplierFieldsSchema = z.object({
  name: z.string().trim().min(1, REQUIRED).max(NAME_MAX, maxLengthMessage(NAME_MAX)),
  taxId: optionalText(20).refine((v) => v !== '', { error: REQUIRED, abort: true }).refine((v) => isValidTaxId(normalizeTaxId(v)), TAX_ID_MESSAGE),
  contactName: optionalText(150),
  phone: optionalPhone,
  email: optionalEmail,
  address: optionalText(300),
  supplyType: z.enum(SUPPLY_TYPES, { error: REQUIRED }),
  category: z.union([z.literal(''), z.enum(SUPPLIER_CATEGORIES)], { error: common('invalidCategory') }).refine((v) => v !== '', REQUIRED),
  paymentTerm: z.enum(SUPPLIER_PAYMENT_TERMS, { error: REQUIRED }),
  // Un select deshabilitado puede llegar como undefined: equivale a "No aplica".
  creditTermDays: z.union([z.literal(''), z.enum(CREDIT_TERM_VALUES)], { error: t('invalidCreditTerm') }).optional()
    .transform((v) => v ?? ''),
  status: z.enum(SUPPLIER_STATUSES, { error: REQUIRED }),
  notes: optionalText(NOTES_MAX),
})

/**
 * Con Crédito o Ambas son obligatorios el plazo (`proveedores.js`; con Contado no aplica) y un teléfono o correo
 * (`SupplierPolicy`).
 */
export const supplierSchema = supplierFieldsSchema.superRefine((values, ctx) => {
  if (values.paymentTerm !== 'CASH' && values.creditTermDays === '') {
    ctx.addIssue({ code: 'custom', path: ['creditTermDays'], message: CREDIT_TERM_REQUIRED })
  }
  if (values.paymentTerm !== 'CASH' && values.phone === '' && values.email === '') {
    ctx.addIssue({ code: 'custom', path: ['phone'], message: CREDIT_CONTACT_REQUIRED })
  }
})

export type SupplierFormInput = z.input<typeof supplierSchema>
export type SupplierFormOutput = z.output<typeof supplierSchema>

export const SUPPLIER_FORM_DEFAULTS: SupplierFormInput = {
  name: '', taxId: '', contactName: '', phone: '', email: '', address: '',
  supplyType: 'BOTH', category: '', paymentTerm: 'CASH', creditTermDays: '', status: 'ACTIVE', notes: '',
}

export const SUPPLIER_FORM_FIELDS = Object.keys(SUPPLIER_FORM_DEFAULTS) as (keyof SupplierFormInput)[]
