import { skipToken } from '@reduxjs/toolkit/query'
import { useProductsAccess } from '@/hooks/access/productsAccess'
import { translator } from '@/shared/i18n'
import { useGetWarehousesQuery } from '@/apis/warehouses/warehousesApi'
import type { Warehouse } from '@/types/warehouses'

const t = translator('inventory')

/** The one the system created has no name of its own: it is shown in the user's language. */
export const warehouseName = ({ name }: Pick<Warehouse, 'name'>) => name ?? t('mainWarehouse')

const NONE: readonly Warehouse[] = []

/**
 * The company's warehouses. While they load, without permission or with an error, it is as if there were only one:
 * forms do not ask for it and the server uses the default one.
 */
export function useWarehouses(companyId: number) {
  const { canSeeHistory: canRead } = useProductsAccess()
  const { data: warehouses = NONE, isLoading, error, refetch } = useGetWarehousesQuery(canRead ? companyId : skipToken)
  const active = warehouses.filter((warehouse) => warehouse.active)
  return {
    warehouses, active, isLoading, error, refetch,
    /** There is something to choose or tell apart. */
    several: active.length > 1,
    defaultId: warehouses.find((warehouse) => warehouse.isDefault)?.id ?? '',
    nameOf: (id: string | null) => {
      const found = warehouses.find((warehouse) => warehouse.id === id)
      return found ? warehouseName(found) : null
    },
  }
}
