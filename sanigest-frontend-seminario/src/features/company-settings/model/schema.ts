import type { Path } from 'react-hook-form'
import { z } from 'zod'
import { NORMALIZED_MONEY, normalizeMoney } from '@/shared/lib/money'
import {
  DATE_FORMATS, FISCAL_YEAR_START_MONTHS, INVOICING_MODES, QUANTITY_DECIMALS, RECEIPT_TYPES, SETTINGS_SECTIONS,
  VALUATION_METHODS, type CompanySettingsBody, type CompanySettingsSections, type ReceiptType, type SettingsSection,
} from './types'

/**
 * Reglas del contrato propuesto (docs/api/company-settings.md). El backend será la autoridad; estos esquemas solo
 * evitan un viaje con datos que seguro rechazaría.
 *
 * - `companySettingsSchema`: el cuerpo del PUT tal como viaja. Lo usa el mock de MSW para responder 400 como el
 *   servidor.
 * - `companySettingsFormSchema`: lo que edita la pantalla. Difiere en los controles de texto de la maqueta
 *   (comprobantes como `"B01, B02"`, ITBIS como número libre) y los convierte al contrato.
 */
const REQUIRED = 'Es obligatorio'
const OPTION = 'Selecciona una opción válida'
const max = (n: number) => `Debe tener como máximo ${n} caracteres`

export const PREFIX_PATTERN = /^[A-Z0-9-]+$/
const PREFIX_MESSAGE = 'Solo letras mayúsculas, números y guion'
export const RECEIPTS_MESSAGE = `Valores permitidos: ${RECEIPT_TYPES.join(', ')}`
const ITBIS_MESSAGE = 'Debe estar entre 0 y 100, con hasta 2 decimales'
const DECIMALS_MESSAGE = 'Debe estar entre 0 y 4'
const CREDIT_TERM_MESSAGE = 'Debe ser un número entero entre 1 y 365'

const money = z.string()
  .refine((v) => !v.trim().startsWith('-'), 'No puede ser negativo')
  .refine((v) => v.trim().startsWith('-') || NORMALIZED_MONEY.test(v), 'Debe ser un monto válido con 2 decimales')

// Vacío solo informa "Es obligatorio", no también el patrón.
const prefix = z.string().min(1, REQUIRED).max(10, max(10))
  .refine((v) => v === '' || PREFIX_PATTERN.test(v), PREFIX_MESSAGE)

/** Porcentaje 0–100 con hasta 2 decimales, comparado como texto (sin `parseFloat`). */
export function isValidRate(value: string): boolean {
  const match = /^(\d{1,3})(?:\.(\d{1,2}))?$/.exec(value.trim())
  if (!match) return false
  const integer = Number(match[1])
  return integer < 100 || (integer === 100 && /^0*$/.test(match[2] ?? ''))
}

/** Fecha de calendario real en formato `YYYY-MM-DD` (sin hora ni zona: es una fecha de negocio). */
function isCalendarDate(value: string): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value)
  if (!match) return false
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])]
  const date = new Date(Date.UTC(year, month - 1, day))
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day
}

/**
 * `"b01 b02,B01"` → `['B01', 'B02']`: separado por comas o espacios, en mayúsculas, sin repetidos y en el orden de
 * `RECEIPT_TYPES`. Devuelve null si algún valor no es un tipo permitido. Vacío es una lista vacía.
 */
export function parseReceiptTypes(text: string): ReceiptType[] | null {
  const tokens = text.split(/[\s,]+/).map((t) => t.trim().toUpperCase()).filter(Boolean)
  if (tokens.some((t) => !(RECEIPT_TYPES as readonly string[]).includes(t))) return null
  const set = new Set(tokens)
  return RECEIPT_TYPES.filter((t) => set.has(t))
}

const general = z.object({
  language: z.literal('es-DO', { error: OPTION }),
  timezone: z.literal('America/Santo_Domingo', { error: OPTION }),
  fiscalYearStartMonth: z.literal(FISCAL_YEAR_START_MONTHS, { error: OPTION }),
  dateFormat: z.enum(DATE_FORMATS, { error: OPTION }),
  // Un input numérico vacío llega como NaN: también es "fuera de rango".
  quantityDecimals: z.literal(QUANTITY_DECIMALS, { error: DECIMALS_MESSAGE }),
})

const finance = z.object({
  openingDate: z.string().refine(isCalendarDate, 'Debe ser una fecha válida').nullable(),
  openingCash: money,
  openingPettyCash: money,
  openingBank: money,
  openingCardsReceivable: money,
  defaultCreditTermDays: z.number({ error: CREDIT_TERM_MESSAGE }).int(CREDIT_TERM_MESSAGE)
    .min(1, CREDIT_TERM_MESSAGE).max(365, CREDIT_TERM_MESSAGE),
})

const inventory = z.object({
  mainWarehouseName: z.string().trim().min(1, REQUIRED).max(100, max(100)),
  valuationMethod: z.enum(VALUATION_METHODS, { error: OPTION }),
  lowStockAlert: z.boolean(),
  blockSalesWithoutStock: z.boolean(),
})

const documents = z.object({
  invoiceDisplayName: z.string().trim().max(150, max(150)),
  invoiceFooter: z.string().trim().max(300, max(300)),
  quotePrefix: prefix,
  receiptPrefix: prefix,
  showLogo: z.boolean(),
  showContact: z.boolean(),
  emailInvoiceOnIssue: z.boolean(),
})

/** Cuerpo del PUT (sin `version`), tal como viaja. */
export const companySettingsSchema = z.object({
  general,
  fiscal: z.object({
    itbisRate: z.string().refine(isValidRate, ITBIS_MESSAGE),
    invoicingMode: z.enum(INVOICING_MODES, { error: OPTION }),
    enabledReceiptTypes: z.array(z.enum(RECEIPT_TYPES, { error: RECEIPTS_MESSAGE }))
      .refine((list) => new Set(list).size === list.length, 'No repitas comprobantes'),
  }),
  finance,
  inventory,
  documents,
}) satisfies z.ZodType<CompanySettingsSections>

/** Lo que edita la pantalla; su salida es el contrato. */
export const companySettingsFormSchema = companySettingsSchema.extend({
  fiscal: z.object({
    itbisRate: z.string().refine(isValidRate, ITBIS_MESSAGE)
      // El contrato usa 2 decimales: `"18"` → `"18.00"`.
      .transform((v) => normalizeMoney(v) ?? v),
    invoicingMode: z.enum(INVOICING_MODES, { error: OPTION }),
    enabledReceiptTypes: z.string().transform((text, ctx) => {
      const parsed = parseReceiptTypes(text)
      if (parsed === null) {
        ctx.addIssue({ code: 'custom', message: RECEIPTS_MESSAGE })
        return z.NEVER
      }
      return parsed
    }),
  }),
})

export type CompanySettingsForm = z.input<typeof companySettingsFormSchema>
export type CompanySettingsFormOutput = z.output<typeof companySettingsFormSchema>

/** `"18.00"` → `"18"`, `"18.50"` → `"18.5"`: como lo mostraría un input numérico. */
function trimRate(rate: string): string {
  return rate.includes('.') ? rate.replace(/0+$/, '').replace(/\.$/, '') : rate
}

/** Datos del servidor → valores del formulario. */
export function toFormValues(settings: CompanySettingsBody): CompanySettingsForm {
  const { general: g, fiscal, finance: f, inventory: i, documents: d } = settings
  return {
    general: g,
    fiscal: { ...fiscal, itbisRate: trimRate(fiscal.itbisRate), enabledReceiptTypes: fiscal.enabledReceiptTypes.join(', ') },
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
  'general.language', 'general.timezone', 'general.fiscalYearStartMonth', 'general.dateFormat', 'general.quantityDecimals',
  'fiscal.itbisRate', 'fiscal.invoicingMode', 'fiscal.enabledReceiptTypes',
  'finance.openingDate', 'finance.openingCash', 'finance.openingPettyCash', 'finance.openingBank',
  'finance.openingCardsReceivable', 'finance.defaultCreditTermDays',
  'inventory.mainWarehouseName', 'inventory.valuationMethod', 'inventory.lowStockAlert', 'inventory.blockSalesWithoutStock',
  'documents.invoiceDisplayName', 'documents.invoiceFooter', 'documents.quotePrefix', 'documents.receiptPrefix',
  'documents.showLogo', 'documents.showContact', 'documents.emailInvoiceOnIssue',
] as const satisfies readonly Path<CompanySettingsForm>[]

export type SettingsField = (typeof SETTINGS_FIELDS)[number]

export function sectionOf(field: string): SettingsSection {
  const section = field.split('.')[0] as SettingsSection
  return (SETTINGS_SECTIONS as readonly string[]).includes(section) ? section : 'general'
}

/**
 * Errores en el formato del backend (`"finance.openingCash: mensaje; ..."`): lo usa el mock para responder 400 como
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
