import { z } from 'zod'
import { CREDIT_CONTACT_REQUIRED, maxLengthMessage, optionalEmail, optionalPhone, optionalText, REQUIRED, TAX_ID_MESSAGE } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { isValidTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import { CREDIT_TERM_DAYS, SUPPLIER_CATEGORIES, SUPPLIER_PAYMENT_TERMS, SUPPLIER_STATUSES, SUPPLY_TYPES } from '@/types/suppliers'

const t = translator('suppliers')
const common = translator('common')

export const NAME_MAX = 200
export const NOTES_MAX = 1000
export const CREDIT_TERM_REQUIRED = t('creditTermRequired')

const CREDIT_TERM_VALUES = CREDIT_TERM_DAYS.map(String) as ['15', '30', '60', '90']

/**
 * The supplier's fields, without cross rules. The form and the mock use it (the mock adds those of the contract), so
 * that both validate the same. The selects arrive as text: empty = not chosen.
 */
export const supplierFieldsSchema = z.object({
  name: z.string().trim().min(1, REQUIRED).max(NAME_MAX, maxLengthMessage(NAME_MAX)),
  taxId: optionalText(20).refine((value) => value !== '', { error: REQUIRED, abort: true }).refine((value) => isValidTaxId(normalizeTaxId(value)), TAX_ID_MESSAGE),
  contactName: optionalText(150),
  phone: optionalPhone,
  email: optionalEmail,
  address: optionalText(300),
  supplyType: z.enum(SUPPLY_TYPES, { error: REQUIRED }),
  category: z.union([z.literal(''), z.enum(SUPPLIER_CATEGORIES)], { error: common('invalidCategory') }).refine((values) => values !== '', REQUIRED),
  paymentTerm: z.enum(SUPPLIER_PAYMENT_TERMS, { error: REQUIRED }),
  // A disabled select may arrive as undefined: it is the same as "No aplica".
  creditTermDays: z.union([z.literal(''), z.enum(CREDIT_TERM_VALUES)], { error: t('invalidCreditTerm') }).optional()
    .transform((values) => values ?? ''),
  status: z.enum(SUPPLIER_STATUSES, { error: REQUIRED }),
  notes: optionalText(NOTES_MAX),
})

/**
 * With Crédito or Ambas the term (`proveedores.js`; with Contado it does not apply) and a phone number or email
 * (`SupplierPolicy`) are required.
 */
export const supplierSchema = supplierFieldsSchema.superRefine((values, context) => {
  if (values.paymentTerm !== 'CASH' && values.creditTermDays === '') {
    context.addIssue({ code: 'custom', path: ['creditTermDays'], message: CREDIT_TERM_REQUIRED })
  }
  if (values.paymentTerm !== 'CASH' && values.phone === '' && values.email === '') {
    context.addIssue({ code: 'custom', path: ['phone'], message: CREDIT_CONTACT_REQUIRED })
  }
})

export type SupplierFormInput = z.input<typeof supplierSchema>
export type SupplierFormOutput = z.output<typeof supplierSchema>

export const SUPPLIER_FORM_DEFAULTS: SupplierFormInput = {
  name: '', taxId: '', contactName: '', phone: '', email: '', address: '',
  supplyType: 'BOTH', category: '', paymentTerm: 'CASH', creditTermDays: '', status: 'ACTIVE', notes: '',
}

export const SUPPLIER_FORM_FIELDS = Object.keys(SUPPLIER_FORM_DEFAULTS) as (keyof SupplierFormInput)[]
