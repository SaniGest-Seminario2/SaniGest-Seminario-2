import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { maxLengthMessage as max, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import {
  COMPANY_LANGUAGES, FISCAL_YEAR_START_MONTHS, INVOICING_MODES, ITBIS_RATES, QUANTITY_DECIMALS, RECEIPT_TYPES, SETTINGS_SECTIONS,
  type CompanySettingsBody, type CompanySettingsSections, type SettingsSection,
} from './types'

const t = translator('company')
const common = translator('common')

/**
 * Reglas del contrato propuesto (docs/api/company-settings.md). El backend será la autoridad; estos esquemas solo
 * evitan un viaje con datos que seguro rechazaría.
 *
 * `companySettingsSchema` es el cuerpo del PUT tal como viaja: lo que edita la pantalla y lo que usa el mock de MSW para
 * responder 400 como el servidor.
 */
const OPTION = common('invalidOption')

export const PREFIX_PATTERN = /^[A-Z0-9-]+$/
const PREFIX_MESSAGE = t('prefixPattern')
const RECEIPTS_MESSAGE = t('allowedValues', { values: RECEIPT_TYPES.join(', ') })
const ITBIS_MESSAGE = t('itbisInvalid')
const DECIMALS_MESSAGE = t('decimalsInvalid')
const CREDIT_TERM_MESSAGE = t('termInvalid')

// Vacío solo informa "Es obligatorio", no también el patrón.
const prefix = z.string().min(1, REQUIRED).max(10, max(10))
  .refine((v) => v === '' || PREFIX_PATTERN.test(v), PREFIX_MESSAGE)

const general = z.object({
  language: z.literal(COMPANY_LANGUAGES, { error: OPTION }),
  timezone: z.literal('America/Santo_Domingo', { error: OPTION }),
  fiscalYearStartMonth: z.literal(FISCAL_YEAR_START_MONTHS, { error: OPTION }),
  // Un input numérico vacío llega como NaN: también es "fuera de rango".
  quantityDecimals: z.literal(QUANTITY_DECIMALS, { error: DECIMALS_MESSAGE }),
})

const finance = z.object({
  defaultCreditTermDays: z.number({ error: CREDIT_TERM_MESSAGE }).int(CREDIT_TERM_MESSAGE)
    .min(1, CREDIT_TERM_MESSAGE).max(365, CREDIT_TERM_MESSAGE),
})

const inventory = z.object({ lowStockAlert: z.boolean() })

const documents = z.object({
  invoiceDisplayName: z.string().trim().max(150, max(150)),
  invoiceFooter: z.string().trim().max(300, max(300)),
  quotePrefix: prefix,
  receiptPrefix: prefix,
  showContact: z.boolean(),
  emailInvoiceOnIssue: z.boolean(),
})

/** Cuerpo del PUT (sin `version`), tal como viaja. */
export const companySettingsSchema = z.object({
  general,
  fiscal: z.object({
    itbisRate: z.enum(ITBIS_RATES, { error: ITBIS_MESSAGE }),
    invoicingMode: z.enum(INVOICING_MODES, { error: OPTION }),
    enabledReceiptTypes: z.array(z.enum(RECEIPT_TYPES, { error: RECEIPTS_MESSAGE }))
      .refine((list) => new Set(list).size === list.length, t('noRepeat')),
  }),
  finance,
  inventory,
  documents,
}) satisfies z.ZodType<CompanySettingsSections>

export type CompanySettingsForm = z.input<typeof companySettingsSchema>
export type CompanySettingsFormOutput = z.output<typeof companySettingsSchema>

/** Datos del servidor → valores del formulario. */
export function toFormValues(settings: CompanySettingsBody): CompanySettingsForm {
  const { general: g, fiscal, finance: f, inventory: i, documents: d } = settings
  return {
    general: g,
    fiscal,
    finance: f,
    inventory: i,
    documents: d,
  }
}

/**
 * Campos del formulario en el orden en que aparecen (subpestaña y posición): decide qué error se enfoca primero y
 * qué errores del servidor se pueden asignar a un campo.
 */
export const SETTINGS_FIELDS = [
  'general.language', 'general.timezone', 'general.fiscalYearStartMonth', 'general.quantityDecimals',
  'fiscal.itbisRate', 'fiscal.invoicingMode', 'fiscal.enabledReceiptTypes',
  'finance.defaultCreditTermDays',
  'inventory.lowStockAlert',
  'documents.invoiceDisplayName', 'documents.invoiceFooter', 'documents.quotePrefix', 'documents.receiptPrefix',
  'documents.showContact', 'documents.emailInvoiceOnIssue',
] as const satisfies readonly Path<CompanySettingsForm>[]

export type SettingsField = (typeof SETTINGS_FIELDS)[number]

export function sectionOf(field: string): SettingsSection {
  const section = field.split('.')[0] as SettingsSection
  return (SETTINGS_SECTIONS as readonly string[]).includes(section) ? section : 'general'
}

/**
 * Errores en el formato del backend (`"finance.defaultCreditTermDays: mensaje; ..."`): lo usa el mock para responder 400 como
 * lo haría el servidor. Un error en un elemento de lista (`enabledReceiptTypes.0`) se informa en la lista.
 */
export function toValidationDetail(error: z.ZodError): string {
  const seen = new Set<string>()
  const parts: string[] = []
  for (const issue of error.issues) {
    const path = issue.path.filter((p) => typeof p === 'string').join('.') || 'body'
    if (seen.has(path)) continue
    seen.add(path)
    parts.push(`${path}: ${issue.message}`)
  }
  return parts.join('; ')
}
