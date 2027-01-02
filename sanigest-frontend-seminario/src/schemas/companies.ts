import { z } from 'zod'
import { EMAIL_MESSAGE, maxLengthMessage as max, REQUIRED, RNC_MESSAGE, TAX_ID_MESSAGE } from '@/shared/forms/fieldSchemas'
import { isValidRnc, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import type { CompanyType, EconomicActivity } from '@/types/company'

/** Same limits and texts as the backend's `CreateCompanyCommand`, so that the user sees the error before submitting. */
const requiredText = (limit: number) => z.string().trim().min(1, REQUIRED).max(limit, max(limit))

export const COMPANY_TYPES = ['PERSONA_JURIDICA', 'PERSONA_FISICA'] as const satisfies readonly CompanyType[]
export const ECONOMIC_ACTIVITIES = ['COMERCIO', 'SERVICIOS', 'MANUFACTURA', 'OTRO'] as const satisfies readonly EconomicActivity[]

/** Countries a company can be opened in: the backend rejects any other (`countryNotAvailable`). */
export const COMPANY_COUNTRIES = ['DO'] as const

export const companySchema = z.object({
  country: z.enum(COMPANY_COUNTRIES, { error: REQUIRED }),
  name: requiredText(150),
  legalName: z.string().trim().max(150, max(150)),
  // The user can type hyphens or spaces; only the digits are sent.
  taxId: z
    .string()
    .transform((value) => value.replace(/[\s-]/g, ''))
    .pipe(z.string().min(1, REQUIRED).refine((value) => value === '' || isValidTaxId(value), TAX_ID_MESSAGE)),
  companyType: z.enum(COMPANY_TYPES, { error: REQUIRED }),
  economicActivity: z.enum(ECONOMIC_ACTIVITIES, { error: REQUIRED }),
  email: requiredText(254).pipe(z.email(EMAIL_MESSAGE)),
  province: requiredText(100),
  municipality: requiredText(100),
  address: z.string().trim().max(255, max(255)),
}).superRefine((values, context) => {
  // Rule of `CompanyTaxIdPolicy`: a legal person is identified with an RNC, not with a national ID.
  if (values.companyType === 'PERSONA_JURIDICA' && isValidTaxId(values.taxId) && !isValidRnc(values.taxId)) {
    context.addIssue({ code: 'custom', path: ['taxId'], message: RNC_MESSAGE })
  }
})

export type CompanyFormInput = z.input<typeof companySchema>
export type CompanyFormOutput = z.output<typeof companySchema>

export const COMPANY_FORM_FIELDS = [
  'country', 'name', 'legalName', 'taxId', 'companyType', 'economicActivity', 'email', 'province', 'municipality', 'address',
] as const satisfies readonly (keyof CompanyFormInput)[]
