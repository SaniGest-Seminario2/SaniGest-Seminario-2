import type { StockLevel, StockLevelParams, StockLimitsInput, StockLot, StockLotParams, StockSerial, StockSerialParams } from '@/types/inventory'
import { baseApi, companyPath } from '@/apis/client'
import type { Page } from '@/types/api'
import { withoutEmptyValues } from '@/apis/client/fileRequest'

/** Page size when all the lots or serial numbers of a product are needed: the maximum. */
export const LOTS_TO_CHOOSE = 100

/** Warehouses and stock by warehouse (catalog-service). The levels change with the same things as the products: same tag. */
export const inventoryApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getStockLevels: build.query<Page<StockLevel>, StockLevelParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/inventory/levels'), params: withoutEmptyValues(params) }),
      providesTags: ['Product'],
    }),
    /** By expiry date. */
    getStockLots: build.query<Page<StockLot>, StockLotParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/inventory/lots'), params: withoutEmptyValues(params) }),
      providesTags: ['Product'],
    }),
    /** By product and serial number, also those that are no longer there. */
    getStockSerials: build.query<Page<StockSerial>, StockSerialParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/inventory/serials'), params: withoutEmptyValues(params) }),
      providesTags: ['Product'],
    }),
    /** All the ones in stock in a warehouse, to count them. */
    getSerialsToCount: build.query<string[], { companyId: number; productId: string; warehouseId: string }>({
      async queryFn({ companyId, ...params }, _api, _options, request) {
        const serials: string[] = []
        for (let page = 0, pages = 1; page < pages; page++) {
          const { data, error } = await request({
            url: companyPath(companyId, '/inventory/serials'), params: withoutEmptyValues({ ...params, status: 'IN_STOCK', page, size: LOTS_TO_CHOOSE }),
          })
          if (error) return { error }
          const result = data as Page<StockSerial>
          pages = result.totalPages
          serials.push(...result.items.map((serial) => serial.serial))
        }
        return { data: serials }
      },
      providesTags: ['Product'],
    }),
    updateStockLevel: build.mutation<StockLevel, {
      companyId: number; productId: string; warehouseId: string; body: StockLimitsInput & { version: number }
    }>({
      query: ({ companyId, productId, warehouseId, body }) => ({
        url: companyPath(companyId, `/inventory/levels/${productId}/${warehouseId}`), method: 'PUT', body: withoutEmptyValues(body),
      }),
      invalidatesTags: ['Product'],
    }),
  }),
})

export const {
  useGetStockLevelsQuery, useGetSerialsToCountQuery, useGetStockLotsQuery, useGetStockSerialsQuery,
  useLazyGetStockSerialsQuery, useUpdateStockLevelMutation, 
} = inventoryApi
