import { z } from 'zod'
import { RNC_MESSAGE, TAX_ID_MESSAGE } from '@/shared/forms/fieldSchemas'
import { isValidRnc, isValidTaxId } from '@/shared/lib/dominicanTaxId'
import type { CompanyType, EconomicActivity } from '@/shared/types/company'

/** Mismos límites y textos que `CompanyRequest` del backend, para que el usuario vea el error antes de enviar. */
const REQUIRED = 'Es obligatorio'
const max = (n: number) => `Debe tener como máximo ${n} caracteres`

const requiredText = (limit: number) => z.string().trim().min(1, REQUIRED).max(limit, max(limit))

export const COMPANY_TYPES = ['PERSONA_JURIDICA', 'PERSONA_FISICA'] as const satisfies readonly CompanyType[]
export const ECONOMIC_ACTIVITIES = ['COMERCIO', 'SERVICIOS', 'MANUFACTURA', 'OTRO'] as const satisfies readonly EconomicActivity[]

export const companySchema = z.object({
  name: requiredText(150),
  legalName: z.string().trim().max(150, max(150)),
  // El usuario puede escribir guiones o espacios; se envían solo los dígitos.
  taxId: z
    .string()
    .transform((value) => value.replace(/[\s-]/g, ''))
    .pipe(z.string().min(1, REQUIRED).refine((v) => v === '' || isValidTaxId(v), TAX_ID_MESSAGE)),
  companyType: z.enum(COMPANY_TYPES, { error: REQUIRED }),
  economicActivity: z.enum(ECONOMIC_ACTIVITIES, { error: REQUIRED }),
  email: requiredText(254).pipe(z.email('Debe ser un correo electrónico válido')),
  province: requiredText(100),
  municipality: requiredText(100),
  address: z.string().trim().max(255, max(255)),
}).superRefine((values, ctx) => {
  // Regla de `CompanyTaxIdPolicy`: una persona jurídica se identifica con RNC, no con cédula.
  if (values.companyType === 'PERSONA_JURIDICA' && isValidTaxId(values.taxId) && !isValidRnc(values.taxId)) {
    ctx.addIssue({ code: 'custom', path: ['taxId'], message: RNC_MESSAGE })
  }
})

export type CompanyFormInput = z.input<typeof companySchema>
export type CompanyFormOutput = z.output<typeof companySchema>

export const COMPANY_FORM_FIELDS = [
  'name', 'legalName', 'taxId', 'companyType', 'economicActivity', 'email', 'province', 'municipality', 'address',
] as const satisfies readonly (keyof CompanyFormInput)[]
