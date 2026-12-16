import { z } from 'zod'
import { isValidRnc, isValidTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import {
  FISCAL_RECEIPT_SERIES, TAX_ID_REQUIRED, type CustomerCategory, type CustomerStatus, type CustomerType,
  type FiscalReceiptType, type PaymentTerm,
} from './types'

/** Mismos límites y textos que `CreateCustomerCommand` y `CustomerPolicy` del backend. */
const REQUIRED = 'Es obligatorio'
const max = (n: number) => `Debe tener como máximo ${n} caracteres`
const PHONE_PATTERN = /^\+?\(?[0-9][0-9 ()-]{6,18}$/
const PHONE_MESSAGE = 'Debe ser un teléfono válido (7 a 20 dígitos, +, espacios, guiones o paréntesis)'

export const CUSTOMER_TYPES = ['INDIVIDUAL', 'LEGAL_ENTITY'] as const satisfies readonly CustomerType[]
export const FISCAL_RECEIPT_TYPES = ['FINAL_CONSUMER', 'TAX_CREDIT', 'SPECIAL_REGIME', 'GOVERNMENTAL'] as const satisfies readonly FiscalReceiptType[]
export const PAYMENT_TERMS = ['CASH', 'CREDIT', 'BOTH'] as const satisfies readonly PaymentTerm[]
export const CATEGORIES = ['REGULAR', 'FREQUENT', 'WHOLESALE', 'CORPORATE'] as const satisfies readonly CustomerCategory[]
export const STATUSES = ['ACTIVE', 'INACTIVE'] as const satisfies readonly CustomerStatus[]

const optionalText = (limit: number) => z.string().trim().max(limit, max(limit))
const optionalPhone = z.string().trim().refine((v) => v === '' || PHONE_PATTERN.test(v), PHONE_MESSAGE)

export const customerSchema = z.object({
  customerType: z.enum(CUSTOMER_TYPES, { error: REQUIRED }),
  fullName: z.string().trim().min(1, REQUIRED).max(200, max(200)),
  taxId: optionalText(20),
  primaryPhone: optionalPhone,
  email: z.string().trim().max(254, max(254)).refine((v) => v === '' || z.email().safeParse(v).success, 'Debe ser un correo electrónico válido'),
  secondaryPhone: optionalPhone,
  address: optionalText(300),
  province: optionalText(100),
  municipality: optionalText(100),
  country: optionalText(100),
  fiscalReceiptType: z.enum(FISCAL_RECEIPT_TYPES, { error: REQUIRED }),
  paymentTerm: z.enum(PAYMENT_TERMS, { error: REQUIRED }),
  category: z.enum(CATEGORIES, { error: REQUIRED }),
  status: z.enum(STATUSES, { error: REQUIRED }),
  notes: optionalText(1000),
}).superRefine((values, ctx) => {
  // Reglas cruzadas de `CustomerPolicy`: el comprobante decide si el documento es obligatorio y el tipo, cuál vale.
  const taxId = normalizeTaxId(values.taxId)
  if (taxId === null) {
    if (TAX_ID_REQUIRED.has(values.fiscalReceiptType)) {
      ctx.addIssue({ code: 'custom', path: ['taxId'], message: `Es obligatorio para el comprobante ${FISCAL_RECEIPT_SERIES[values.fiscalReceiptType]}` })
    }
    return
  }
  if (values.taxId.length > 20) return
  if (values.customerType === 'LEGAL_ENTITY' && !isValidRnc(taxId)) {
    ctx.addIssue({ code: 'custom', path: ['taxId'], message: 'Debe ser un RNC válido (9 dígitos)' })
  } else if (values.customerType === 'INDIVIDUAL' && !isValidTaxId(taxId)) {
    ctx.addIssue({ code: 'custom', path: ['taxId'], message: 'Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido' })
  }
})

export type CustomerFormInput = z.input<typeof customerSchema>
export type CustomerFormOutput = z.output<typeof customerSchema>

export const CUSTOMER_FORM_DEFAULTS: CustomerFormInput = {
  customerType: 'INDIVIDUAL', fullName: '', taxId: '', primaryPhone: '', email: '', secondaryPhone: '',
  address: '', province: '', municipality: '', country: 'República Dominicana',
  fiscalReceiptType: 'FINAL_CONSUMER', paymentTerm: 'CASH', category: 'REGULAR', status: 'ACTIVE', notes: '',
}

export const CUSTOMER_FORM_FIELDS = Object.keys(CUSTOMER_FORM_DEFAULTS) as (keyof CustomerFormInput)[]
