import { TAX_RATES, type TaxRate } from '@/features/products/model/types'
import { translator } from '@/shared/i18n'

const t = translator('company')
const doc = translator('documents')

/**
 * Contrato **propuesto** de la configuración de empresa (aún sin backend). Ver docs/api/company-settings.md: si el
 * backend lo cambia, se actualizan este archivo y ese documento juntos.
 */

export const FISCAL_YEAR_START_MONTHS = [1, 4, 7, 10] as const
export const QUANTITY_DECIMALS = [0, 1, 2, 3, 4] as const
export const INVOICING_MODES = ['UNSET', 'ELECTRONIC', 'TRADITIONAL'] as const
export const RECEIPT_TYPES = ['B01', 'B02', 'B14', 'B15'] as const

export type ReceiptType = (typeof RECEIPT_TYPES)[number]

export const ITBIS_RATES = TAX_RATES

export const COMPANY_LANGUAGES = ['es-DO', 'en-US'] as const

export type GeneralSettings = {
  language: (typeof COMPANY_LANGUAGES)[number]
  timezone: 'America/Santo_Domingo'
  /** Período "Ejercicio fiscal" de los reportes. */
  fiscalYearStartMonth: (typeof FISCAL_YEAR_START_MONTHS)[number]
  /** El dinero siempre usa 2 decimales; esto aplica solo a cantidades (inventario, ventas). */
  quantityDecimals: (typeof QUANTITY_DECIMALS)[number]
}

export type FiscalSettings = {
  /** Tasa general en %; los exentos se marcan en el catálogo. */
  itbisRate: TaxRate
  invoicingMode: (typeof INVOICING_MODES)[number]
  /** Los que se ofrecen al facturar; vacío, todos. La nota de crédito no se elige. */
  enabledReceiptTypes: ReceiptType[]
}

export type FinanceSettings = {
  /** Días, entero 1–365. */
  defaultCreditTermDays: number
}

export type InventorySettings = {
  /** La tarjeta "Stock bajo" del inicio. */
  lowStockAlert: boolean
}

export type DocumentSettings = {
  /** Vacío = se usa el nombre comercial de la empresa. */
  invoiceDisplayName: string
  invoiceFooter: string
  quotePrefix: string
  receiptPrefix: string
  /** El correo de la empresa en los documentos impresos. */
  showContact: boolean
  emailInvoiceOnIssue: boolean
}

/** Las 5 secciones: lo que edita el formulario y lo que se envía en el PUT. */
export type CompanySettingsSections = {
  general: GeneralSettings
  fiscal: FiscalSettings
  finance: FinanceSettings
  inventory: InventorySettings
  documents: DocumentSettings
}

export type CompanySettingsBody = CompanySettingsSections & {
  companyId: number
  /** Concurrencia optimista: el PUT la devuelve y el servidor responde 409 si ya cambió. */
  version: number
  updatedAt: string | null
  /** UUID interno del usuario que guardó por última vez. */
  updatedBy: string | null
}

export type UpdateCompanySettingsRequest = CompanySettingsSections & { version: number }

export type SettingsSection = keyof CompanySettingsSections

/** Orden de las subpestañas (el de la maqueta). */
export const SETTINGS_SECTIONS = ['general', 'fiscal', 'finance', 'inventory', 'documents'] as const satisfies readonly SettingsSection[]

export const SECTION_LABELS: Readonly<Record<SettingsSection, string>> = {
  general: t('general'),
  fiscal: t('fiscal'),
  finance: t('finance'),
  inventory: doc('inventory'),
  documents: t('documents'),
}
