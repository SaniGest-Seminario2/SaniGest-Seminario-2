import { skipToken } from '@reduxjs/toolkit/query'
import { usePermission } from '@/hooks/company/usePermission'
import { DEFAULT_QUANTITY_DECIMALS } from '@/shared/lib/quantity'
import { useGetCompanySettingsQuery } from '@/apis/company-settings/companySettingsApi'
import { RECEIPT_TYPES, NCF_SERIES, type ReceiptType } from '@/types/documents'
import { ITBIS_RATES } from '@/types/companySettings'

export const DEFAULT_ITBIS_RATE = '18.00'
export const DEFAULT_CREDIT_TERM_DAYS = 30

const DEFAULT_EXPIRY_ALERT_DAYS: readonly number[] = [30, 15, 7]

export type DocumentDefaults = {
  itbisRate: string; creditTermDays: number; quantityDecimals: number
  /** The receipts the company issues on its invoices. */
  receiptTypes: readonly ReceiptType[]
  lowStockAlert: boolean
  /** It can sell more than there is. Without the settings, no: the server decides again. */
  allowNegativeStock: boolean
  /** How many days before its expiry date a lot is warned about, from most to fewest. Empty: never. */
  expiryAlertDays: readonly number[]
  fiscalYearStartMonth: number
}

/**
 * Values from the company settings that the other screens use: any member reads them, even if they cannot open the
 * settings screen. With an error or while loading, the default values are used.
 */
export function useDocumentDefaults(companyId: number): DocumentDefaults {
  const canRead = usePermission('COMPANY_READ')
  const { data } = useGetCompanySettingsQuery(canRead ? companyId : skipToken)
  const enabled = data?.fiscal.enabledReceiptTypes ?? []
  return {
    itbisRate: data && ITBIS_RATES.includes(data.fiscal.itbisRate) ? data.fiscal.itbisRate : DEFAULT_ITBIS_RATE,
    creditTermDays: data?.finance.defaultCreditTermDays ?? DEFAULT_CREDIT_TERM_DAYS,
    quantityDecimals: data?.general.quantityDecimals ?? DEFAULT_QUANTITY_DECIMALS,
    receiptTypes: enabled.length === 0 ? RECEIPT_TYPES : RECEIPT_TYPES.filter((type) => enabled.some((series) => series === NCF_SERIES[type])),
    lowStockAlert: data?.inventory.lowStockAlert ?? true,
    allowNegativeStock: data?.inventory.allowNegativeStock ?? false,
    expiryAlertDays: data?.inventory.expiryAlertDays ?? DEFAULT_EXPIRY_ALERT_DAYS,
    fiscalYearStartMonth: data?.general.fiscalYearStartMonth ?? 1,
  }
}
