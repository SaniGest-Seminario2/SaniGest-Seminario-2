import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { maxLengthMessage as max, REQUIRED } from '@/shared/forms/fieldSchemas'
import { translator } from '@/shared/i18n'
import {
  COMPANY_LANGUAGES, FISCAL_YEAR_START_MONTHS, INVOICING_MODES, ITBIS_RATES, QUANTITY_DECIMALS, RECEIPT_TYPES, SETTINGS_SECTIONS,
  type CompanySettingsBody, type CompanySettingsSections, type SettingsSection,
} from '@/types/companySettings'

const t = translator('company')
const common = translator('common')

/**
 * Rules of the proposed contract (docs/api/company-settings.md). The backend will be the authority; these schemas only
 * save a trip with data it would surely reject.
 *
 * `companySettingsSchema` is the body of the PUT exactly as it travels: what the screen edits and what the MSW mock uses
 * to answer 400 like the server.
 */
const OPTION = common('invalidOption')

export const PREFIX_PATTERN = /^[A-Z0-9-]+$/
const PREFIX_MESSAGE = t('prefixPattern')
const RECEIPTS_MESSAGE = t('allowedValues', { values: RECEIPT_TYPES.join(', ') })
const ITBIS_MESSAGE = t('itbisInvalid')
const DECIMALS_MESSAGE = t('decimalsInvalid')
const CREDIT_TERM_MESSAGE = t('termInvalid')

// Empty only reports "Es obligatorio", not the pattern as well.
const prefix = z.string().min(1, REQUIRED).max(10, max(10))
  .refine((value) => value === '' || PREFIX_PATTERN.test(value), PREFIX_MESSAGE)

const general = z.object({
  language: z.literal(COMPANY_LANGUAGES, { error: OPTION }),
  timezone: z.literal('America/Santo_Domingo', { error: OPTION }),
  fiscalYearStartMonth: z.literal(FISCAL_YEAR_START_MONTHS, { error: OPTION }),
  // An empty numeric input arrives as NaN: it is also "out of range".
  quantityDecimals: z.literal(QUANTITY_DECIMALS, { error: DECIMALS_MESSAGE }),
})

const finance = z.object({
  defaultCreditTermDays: z.number({ error: CREDIT_TERM_MESSAGE }).int(CREDIT_TERM_MESSAGE)
    .min(1, CREDIT_TERM_MESSAGE).max(365, CREDIT_TERM_MESSAGE),
})

/** What is typed (`"30, 15, 7"`) → the list that travels. A text that is not a number stays as NaN and is rejected. */
export const parseAlertDays = (value: unknown): number[] =>
  (Array.isArray(value) ? value : String(value ?? '').split(',')).map((day) => String(day).trim()).filter(Boolean).map(Number)

const inventory = z.object({
  lowStockAlert: z.boolean(),
  allowNegativeStock: z.boolean(),
  // The list has a single field, so its error is that of the list and not that of an item.
  expiryAlertDays: z.custom<number[]>(
    (days) => Array.isArray(days) && days.length <= 5 && days.every((day) => Number.isInteger(day) && day >= 1 && day <= 365), t('expiryAlertInvalid')),
})

const documents = z.object({
  invoiceDisplayName: z.string().trim().max(150, max(150)),
  invoiceFooter: z.string().trim().max(300, max(300)),
  quotePrefix: prefix,
  receiptPrefix: prefix,
  showContact: z.boolean(),
  emailInvoiceOnIssue: z.boolean(),
})

/** Body of the PUT (without `version`), exactly as it travels. */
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

/** Server data → form values. */
export function toFormValues(settings: CompanySettingsBody): CompanySettingsForm {
  const { general: group, fiscal, finance: field, inventory: index, documents: day } = settings
  return {
    general: group,
    fiscal,
    finance: field,
    inventory: index,
    documents: day,
  }
}

/**
 * Form fields in the order they appear (subtab and position): it decides which error is focused first and which
 * server errors can be assigned to a field.
 */
export const SETTINGS_FIELDS = [
  'general.language', 'general.timezone', 'general.fiscalYearStartMonth', 'general.quantityDecimals',
  'fiscal.itbisRate', 'fiscal.invoicingMode', 'fiscal.enabledReceiptTypes',
  'finance.defaultCreditTermDays',
  'inventory.lowStockAlert', 'inventory.allowNegativeStock', 'inventory.expiryAlertDays',
  'documents.invoiceDisplayName', 'documents.invoiceFooter', 'documents.quotePrefix', 'documents.receiptPrefix',
  'documents.showContact', 'documents.emailInvoiceOnIssue',
] as const satisfies readonly Path<CompanySettingsForm>[]

export type SettingsField = (typeof SETTINGS_FIELDS)[number]

export function sectionOf(field: string): SettingsSection {
  const section = field.split('.')[0] as SettingsSection
  return (SETTINGS_SECTIONS as readonly string[]).includes(section) ? section : 'general'
}

/**
 * Errors in the backend's format (`"finance.defaultCreditTermDays: mensaje; ..."`): the mock uses it to answer 400 as the
 * server would. An error in a list item (`enabledReceiptTypes.0`) is reported on the list.
 */
export function toValidationDetail(error: z.ZodError): string {
  const seen = new Set<string>()
  const parts: string[] = []
  for (const issue of error.issues) {
    const path = issue.path.filter((propertyKey) => typeof propertyKey === 'string').join('.') || 'body'
    if (seen.has(path)) continue
    seen.add(path)
    parts.push(`${path}: ${issue.message}`)
  }
  return parts.join('; ')
}
