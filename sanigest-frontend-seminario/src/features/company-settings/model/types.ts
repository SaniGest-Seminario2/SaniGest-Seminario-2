import { TAX_RATES, type TaxRate } from '@/features/products/model/types'
import { translator } from '@/shared/i18n'

const t = translator('company')
const doc = translator('documents')

/**
 * **Proposed** contract of the company settings (still without a backend). See docs/api/company-settings.md: if
 * the backend changes it, this file and that document are updated together.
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
  /** "Ejercicio fiscal" period of the reports. */
  fiscalYearStartMonth: (typeof FISCAL_YEAR_START_MONTHS)[number]
  /** Money always uses 2 decimals; this applies only to quantities (inventory, sales). */
  quantityDecimals: (typeof QUANTITY_DECIMALS)[number]
}

export type FiscalSettings = {
  /** General rate in %; the exempt ones are marked in the catalog. */
  itbisRate: TaxRate
  invoicingMode: (typeof INVOICING_MODES)[number]
  /** The ones offered when invoicing; empty, all of them. The credit note is not chosen. */
  enabledReceiptTypes: ReceiptType[]
}

export type FinanceSettings = {
  /** Days, integer 1–365. */
  defaultCreditTermDays: number
}

export type InventorySettings = {
  /** The "Stock bajo" card on the home page. */
  lowStockAlert: boolean
}

export type DocumentSettings = {
  /** Empty = the company's trade name is used. */
  invoiceDisplayName: string
  invoiceFooter: string
  quotePrefix: string
  receiptPrefix: string
  /** The company's email on the printed documents. */
  showContact: boolean
  emailInvoiceOnIssue: boolean
}

/** The 5 sections: what the form edits and what is sent in the PUT. */
export type CompanySettingsSections = {
  general: GeneralSettings
  fiscal: FiscalSettings
  finance: FinanceSettings
  inventory: InventorySettings
  documents: DocumentSettings
}

export type CompanySettingsBody = CompanySettingsSections & {
  companyId: number
  /** Optimistic concurrency: the PUT returns it and the server answers 409 if it already changed. */
  version: number
  updatedAt: string | null
  /** Internal UUID of the user who last saved. */
  updatedBy: string | null
}

export type UpdateCompanySettingsRequest = CompanySettingsSections & { version: number }

export type SettingsSection = keyof CompanySettingsSections

/** Order of the subtabs (the mockup's). */
export const SETTINGS_SECTIONS = ['general', 'fiscal', 'finance', 'inventory', 'documents'] as const satisfies readonly SettingsSection[]

export const SECTION_LABELS: Readonly<Record<SettingsSection, string>> = {
  general: t('general'),
  fiscal: t('fiscal'),
  finance: t('finance'),
  inventory: doc('inventory'),
  documents: t('documents'),
}
