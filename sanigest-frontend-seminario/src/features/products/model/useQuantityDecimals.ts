import { skipToken } from '@reduxjs/toolkit/query'
import { useGetCompanySettingsQuery } from '@/features/company-settings/api/companySettingsApi'
import { usePermission } from '@/features/company/usePermission'
import { DEFAULT_QUANTITY_DECIMALS } from '@/shared/lib/quantity'

/**
 * Decimales de las cantidades según la configuración de la empresa. Sin `COMPANY_SETTINGS_READ` (solo lo tienen algunos
 * roles) no se pide; así, con error o mientras carga, se usa el valor por defecto.
 */
export function useQuantityDecimals(companyId: number): number {
  const canRead = usePermission('COMPANY_SETTINGS_READ')
  const { data } = useGetCompanySettingsQuery(canRead ? companyId : skipToken)
  return data?.general.quantityDecimals ?? DEFAULT_QUANTITY_DECIMALS
}
