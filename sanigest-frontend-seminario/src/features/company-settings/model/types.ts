import { TAX_RATES, type TaxRate } from '@/features/products/model/types'

/**
 * Contrato **propuesto** de la configuración de empresa (aún sin backend). Ver docs/api/company-settings.md: si el
 * backend lo cambia, se actualizan este archivo y ese documento juntos.
 */

export const FISCAL_YEAR_START_MONTHS = [1, 4, 7, 10] as const
export const DATE_FORMATS = ['DD/MM/YYYY', 'YYYY-MM-DD'] as const
export const QUANTITY_DECIMALS = [0, 1, 2, 3, 4] as const
export const INVOICING_MODES = ['UNSET', 'ELECTRONIC', 'TRADITIONAL'] as const
export const RECEIPT_TYPES = ['B01', 'B02', 'B04', 'B14', 'B15'] as const
export const VALUATION_METHODS = ['UNSET', 'WEIGHTED_AVERAGE', 'FIFO'] as const

export type ReceiptType = (typeof RECEIPT_TYPES)[number]

export const ITBIS_RATES = TAX_RATES

export type GeneralSettings = {
  language: 'es-DO'
  timezone: 'America/Santo_Domingo'
  fiscalYearStartMonth: (typeof FISCAL_YEAR_START_MONTHS)[number]
  dateFormat: (typeof DATE_FORMATS)[number]
  /** El dinero siempre usa 2 decimales; esto aplica solo a cantidades (inventario, ventas). */
  quantityDecimals: (typeof QUANTITY_DECIMALS)[number]
}

export type FiscalSettings = {
  /** Tasa general en %; los exentos se marcan en el catálogo. */
  itbisRate: TaxRate
  invoicingMode: (typeof INVOICING_MODES)[number]
  enabledReceiptTypes: ReceiptType[]
}

export type FinanceSettings = {
  /** Fecha de negocio `YYYY-MM-DD`, interpretada en America/Santo_Domingo. */
  openingDate: string | null
  /** Dinero: string decimal con 2 decimales, ≥ 0 (el backend usa BigDecimal). */
  openingCash: string
  openingPettyCash: string
  openingBank: string
  openingCardsReceivable: string
  /** Días, entero 1–365. */
  defaultCreditTermDays: number
}

export type InventorySettings = {
  mainWarehouseName: string
  valuationMethod: (typeof VALUATION_METHODS)[number]
  lowStockAlert: boolean
  blockSalesWithoutStock: boolean
}

export type DocumentSettings = {
  /** Vacío = se usa el nombre comercial de la empresa. */
  invoiceDisplayName: string
  invoiceFooter: string
  quotePrefix: string
  receiptPrefix: string
  showLogo: boolean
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
  general: 'General',
  fiscal: 'Fiscal',
  finance: 'Finanzas',
  inventory: 'Inventario',
  documents: 'Documentos',
}
