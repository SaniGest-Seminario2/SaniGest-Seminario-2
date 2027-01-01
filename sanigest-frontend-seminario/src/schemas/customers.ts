import { z } from 'zod'
import { CREDIT_CONTACT_REQUIRED, maxLengthMessage as max, optionalEmail, optionalPhone, optionalText, REQUIRED, RNC_MESSAGE, TAX_ID_MESSAGE } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import { DEFAULT_COUNTRY, isCountry } from '@/shared/lib/countries'
import { isValidRnc, isValidTaxId, normalizeTaxId } from '@/shared/lib/dominicanTaxId'
import {
  FISCAL_RECEIPT_SERIES, TAX_ID_REQUIRED, type CustomerCategory, type CustomerStatus, type CustomerType,
  type FiscalReceiptType, type PaymentTerm,
} from '@/types/customers'

const t = translator('customers')

/** Same limits and texts as the backend's `CreateCustomerCommand` and `CustomerPolicy`. */

export const CUSTOMER_TYPES = ['INDIVIDUAL', 'LEGAL_ENTITY'] as const satisfies readonly CustomerType[]
export const FISCAL_RECEIPT_TYPES = ['FINAL_CONSUMER', 'TAX_CREDIT', 'SPECIAL_REGIME', 'GOVERNMENTAL'] as const satisfies readonly FiscalReceiptType[]
export const PAYMENT_TERMS = ['CASH', 'CREDIT', 'BOTH'] as const satisfies readonly PaymentTerm[]
export const CATEGORIES = ['REGULAR', 'FREQUENT', 'WHOLESALE', 'CORPORATE'] as const satisfies readonly CustomerCategory[]
export const STATUSES = ['ACTIVE', 'INACTIVE'] as const satisfies readonly CustomerStatus[]

export const customerSchema = z.object({
  customerType: z.enum(CUSTOMER_TYPES, { error: REQUIRED }),
  fullName: z.string().trim().min(1, REQUIRED).max(200, max(200)),
  taxId: optionalText(20),
  primaryPhone: optionalPhone,
  email: optionalEmail,
  secondaryPhone: optionalPhone,
  address: optionalText(300),
  province: optionalText(100),
  municipality: optionalText(100),
  country: z.string().trim().refine((code) => code === '' || isCountry(code), t('unknownCountry')),
  fiscalReceiptType: z.enum(FISCAL_RECEIPT_TYPES, { error: REQUIRED }),
  paymentTerm: z.enum(PAYMENT_TERMS, { error: REQUIRED }),
  category: z.enum(CATEGORIES, { error: REQUIRED }),
  status: z.enum(STATUSES, { error: REQUIRED }),
  notes: optionalText(1000),
}).superRefine((values, context) => {
  if (values.paymentTerm !== 'CASH' && values.primaryPhone === '' && values.email === '') {
    context.addIssue({ code: 'custom', path: ['primaryPhone'], message: CREDIT_CONTACT_REQUIRED })
  }
  // Cross rules of `CustomerPolicy`: the receipt decides whether the document is required and the type, which one is valid.
  const taxId = normalizeTaxId(values.taxId)
  if (taxId === null) {
    if (TAX_ID_REQUIRED.has(values.fiscalReceiptType)) {
      context.addIssue({ code: 'custom', path: ['taxId'], message: t('requiredForReceipt', { series: FISCAL_RECEIPT_SERIES[values.fiscalReceiptType] }) })
    }
    return
  }
  if (values.taxId.length > 20) return
  if (values.customerType === 'LEGAL_ENTITY' && !isValidRnc(taxId)) {
    context.addIssue({ code: 'custom', path: ['taxId'], message: RNC_MESSAGE })
  } else if (values.customerType === 'INDIVIDUAL' && !isValidTaxId(taxId)) {
    context.addIssue({ code: 'custom', path: ['taxId'], message: TAX_ID_MESSAGE })
  }
})

export type CustomerFormInput = z.input<typeof customerSchema>
export type CustomerFormOutput = z.output<typeof customerSchema>

export const CUSTOMER_FORM_DEFAULTS: CustomerFormInput = {
  customerType: 'INDIVIDUAL', fullName: '', taxId: '', primaryPhone: '', email: '', secondaryPhone: '',
  address: '', province: '', municipality: '', country: DEFAULT_COUNTRY,
  fiscalReceiptType: 'FINAL_CONSUMER', paymentTerm: 'CASH', category: 'REGULAR', status: 'ACTIVE', notes: '',
}

export const CUSTOMER_FORM_FIELDS = Object.keys(CUSTOMER_FORM_DEFAULTS) as (keyof CustomerFormInput)[]
