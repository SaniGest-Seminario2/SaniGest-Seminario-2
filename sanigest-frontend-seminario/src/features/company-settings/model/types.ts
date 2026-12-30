import { TAX_RATES } from '@/features/products/model/types'
import type { Schemas } from '@/shared/api'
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

export type GeneralSettings = Schemas['CompanySettingsBody.General']

export type FiscalSettings = Schemas['CompanySettingsBody.Fiscal']

export type FinanceSettings = Schemas['CompanySettingsBody.Finance']

export type InventorySettings = Schemas['CompanySettingsBody.Inventory']

export type DocumentSettings = Schemas['CompanySettingsBody.Documents']

/** The 5 sections: what the form edits and what is sent in the PUT. */
export type CompanySettingsSections = Pick<CompanySettingsBody, 'general' | 'fiscal' | 'finance' | 'inventory' | 'documents'>

export type CompanySettingsBody = Schemas['CompanySettingsBody']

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
