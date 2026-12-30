import { skipToken } from '@reduxjs/toolkit/query'
import { useGetCompanySettingsQuery } from '@/features/company-settings/api/companySettingsApi'
import { usePermission } from '@/features/company/usePermission'
import { DEFAULT_QUANTITY_DECIMALS } from '@/shared/lib/quantity'

/**
 * Decimals of the quantities according to the company settings, which any member reads. With an error or while loading,
 * the default value is used.
 */
export function useQuantityDecimals(companyId: number): number {
  const canRead = usePermission('COMPANY_READ')
  const { data } = useGetCompanySettingsQuery(canRead ? companyId : skipToken)
  return data?.general.quantityDecimals ?? DEFAULT_QUANTITY_DECIMALS
}
