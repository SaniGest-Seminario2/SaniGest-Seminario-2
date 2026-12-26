import { skipToken } from '@reduxjs/toolkit/query'
import { usePermission } from '@/features/company/usePermission'
import { DEFAULT_QUANTITY_DECIMALS } from '@/shared/lib/quantity'
import { useGetCompanySettingsQuery } from '../api/companySettingsApi'
import { ITBIS_RATES } from './types'

export const DEFAULT_ITBIS_RATE = '18.00'
export const DEFAULT_CREDIT_TERM_DAYS = 30

export type DocumentDefaults = { itbisRate: string; creditTermDays: number; quantityDecimals: number }

/**
 * Valores de la configuración de la empresa que usan los documentos comerciales (compras, facturas). Sin
 * `COMPANY_SETTINGS_READ` no se pide; con error o mientras carga, se usan los valores por defecto.
 */
export function useDocumentDefaults(companyId: number): DocumentDefaults {
  const canRead = usePermission('COMPANY_SETTINGS_READ')
  const { data } = useGetCompanySettingsQuery(canRead ? companyId : skipToken)
  return {
    itbisRate: data && ITBIS_RATES.includes(data.fiscal.itbisRate) ? data.fiscal.itbisRate : DEFAULT_ITBIS_RATE,
    creditTermDays: data?.finance.defaultCreditTermDays ?? DEFAULT_CREDIT_TERM_DAYS,
    quantityDecimals: data?.general.quantityDecimals ?? DEFAULT_QUANTITY_DECIMALS,
  }
}
